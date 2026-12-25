package com.bookledger.ui.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.remote.homeserver.HomeServerCoverResult
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.DuplicateBookInfo
import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.lookup.DefaultHeuristicQueryRefiner
import com.bookledger.domain.lookup.OnDeviceCoverOcr
import com.bookledger.domain.lookup.QueryRefiner
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.CoverRecognitionEngine
import com.bookledger.domain.model.RecognitionSettingsHelper
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ScanState {
    data object Idle : ScanState
    data object Scanning : ScanState
    data class Stabilizing(val isbn13: String) : ScanState
    data class Fetching(val isbn13: String) : ScanState
    data class RecognizingCover(val engineLabel: String = "표지") : ScanState
    data class OcrChipSelection(val blocks: List<String>, val fallbackReason: String) : ScanState
    data class SearchingCandidates(val queryText: String) : ScanState
    data class Candidates(val queryText: String, val items: List<BookMetadata>) : ScanState
    data class Duplicate(val info: DuplicateBookInfo) : ScanState
    data class Error(val isbn13: String? = null, val message: String) : ScanState
}

data class ScannerUiState(
    val scanState: ScanState = ScanState.Idle,
    val isTorchOn: Boolean = false,
    val hasCameraPermission: Boolean = false
)

sealed interface ScannerUiEffect {
    data object TriggerHaptic : ScannerUiEffect
    data class NavigateToEditor(val isbn13: String?) : ScannerUiEffect
    data class NavigateToDetail(val bookId: Long) : ScannerUiEffect
}

class ScannerViewModel(
    private val bookRepository: BookRepository,
    private val bookLookupDataSource: BookLookupDataSource,
    private val geminiRecognizer: BookCoverRecognizer,
    private val openRouterRecognizer: BookCoverRecognizer,
    private val onDeviceCoverOcr: OnDeviceCoverOcr,
    private val engineOrderProvider: suspend () -> List<CoverRecognitionEngine> = {
        RecognitionSettingsHelper.DEFAULT_ENGINE_ORDER
    },
    private val pendingBookPrefill: MutableStateFlow<BookMetadata?>,
    private val queryRefiner: QueryRefiner = DefaultHeuristicQueryRefiner(),
    private val homeServerCoverPipeline: (suspend (ByteArray) -> Result<HomeServerCoverResult>?)? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    private val _effects = Channel<ScannerUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var lastCandidateIsbn: String? = null
    private var lastCandidateCount: Int = 0
    private var lastCandidateTimestampMs: Long = 0L

    fun onPermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(
                hasCameraPermission = granted,
                scanState = if (granted) ScanState.Scanning else ScanState.Idle
            )
        }
    }

    fun toggleTorch() {
        _uiState.update { it.copy(isTorchOn = !it.isTorchOn) }
    }

    fun onIsbnCandidate(isbn13: String, pauseAnalyzer: () -> Unit) {
        val currentState = _uiState.value.scanState
        if (currentState !is ScanState.Scanning && currentState !is ScanState.Stabilizing) {
            return
        }

        val now = System.currentTimeMillis()
        if (isbn13 == lastCandidateIsbn && (now - lastCandidateTimestampMs) <= 1_000L) {
            lastCandidateCount++
        } else {
            lastCandidateIsbn = isbn13
            lastCandidateCount = 1
            lastCandidateTimestampMs = now
            _uiState.update { it.copy(scanState = ScanState.Stabilizing(isbn13)) }
        }

        val stabilizedByFrames = lastCandidateCount >= 2
        val stabilizedByTime = (now - lastCandidateTimestampMs) >= 300L && isbn13 == lastCandidateIsbn
        if (stabilizedByFrames || stabilizedByTime) {
            pauseAnalyzer()
            viewModelScope.launch {
                _effects.send(ScannerUiEffect.TriggerHaptic)
            }
            resolveIsbn(isbn13)
        }
    }

    fun resolveIsbn(isbn13: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(scanState = ScanState.Fetching(isbn13)) }

            val duplicate = bookRepository.findDuplicateByIsbn13(isbn13)
            if (duplicate != null) {
                _uiState.update { it.copy(scanState = ScanState.Duplicate(duplicate)) }
                return@launch
            }

            val lookup = bookLookupDataSource.findByIsbn(isbn13)
            lookup.fold(
                onSuccess = {
                    _effects.send(ScannerUiEffect.NavigateToEditor(isbn13))
                    resetToScanning()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            scanState = ScanState.Error(
                                isbn13 = isbn13,
                                message = error.message ?: "도서 정보를 불러오지 못했습니다."
                            )
                        )
                    }
                }
            )
        }
    }

    fun onCoverImageCaptured(isbnFromPhoto: String?, jpegBytes: ByteArray) {
        if (isbnFromPhoto != null) {
            // Skip LLM/OCR entirely when an ISBN-13 barcode is found inside the captured photo.
            viewModelScope.launch { _effects.send(ScannerUiEffect.TriggerHaptic) }
            resolveIsbn(isbnFromPhoto)
            return
        }

        viewModelScope.launch {
            var lastErrorMessage: String? = null
            var lastOcrBlocks: List<String>? = null

            // Stage 1 (optional): HomeServer one-stop cover recognition + search
            if (homeServerCoverPipeline != null) {
                _uiState.update { it.copy(scanState = ScanState.RecognizingCover("홈서버")) }
                val hsResult = homeServerCoverPipeline.invoke(jpegBytes)
                if (hsResult != null) {
                    if (hsResult.isSuccess) {
                        val cover = hsResult.getOrThrow()
                        if (cover.candidates.isNotEmpty()) {
                            _uiState.update {
                                it.copy(
                                    scanState = ScanState.Candidates(
                                        queryText = cover.extractedQuery.title,
                                        items = cover.candidates
                                    )
                                )
                            }
                            return@launch
                        }
                        searchCandidates(cover.extractedQuery.title, cover.extractedQuery.author)
                        return@launch
                    } else {
                        lastErrorMessage = hsResult.exceptionOrNull()?.message ?: "홈서버 인식 실패"
                    }
                }
            }

            val order = engineOrderProvider().ifEmpty { RecognitionSettingsHelper.DEFAULT_ENGINE_ORDER }

            for ((index, engine) in order.withIndex()) {
                val isLast = index == order.lastIndex
                when (engine) {
                    CoverRecognitionEngine.GEMINI -> {
                        if (!geminiRecognizer.isConfigured()) continue
                        _uiState.update { it.copy(scanState = ScanState.RecognizingCover("Gemini")) }
                        val result = geminiRecognizer.extractBookQuery(jpegBytes)
                        if (result.isSuccess) {
                            val query = result.getOrThrow()
                            searchCandidates(query.title, query.author)
                            return@launch
                        }
                        lastErrorMessage = result.exceptionOrNull()?.message ?: "Gemini 인식 실패"
                    }

                    CoverRecognitionEngine.OPENROUTER -> {
                        if (!openRouterRecognizer.isConfigured()) continue
                        _uiState.update { it.copy(scanState = ScanState.RecognizingCover("OpenRouter")) }
                        val result = openRouterRecognizer.extractBookQuery(jpegBytes)
                        if (result.isSuccess) {
                            val query = result.getOrThrow()
                            searchCandidates(query.title, query.author)
                            return@launch
                        }
                        lastErrorMessage = result.exceptionOrNull()?.message ?: "OpenRouter 인식 실패"
                    }

                    CoverRecognitionEngine.ON_DEVICE_OCR -> {
                        _uiState.update { it.copy(scanState = ScanState.RecognizingCover("온디바이스 OCR")) }
                        val blocks = onDeviceCoverOcr.extractTextBlocks(jpegBytes)
                        lastOcrBlocks = blocks
                        if (blocks.isNotEmpty() || isLast) {
                            _uiState.update {
                                it.copy(
                                    scanState = ScanState.OcrChipSelection(
                                        blocks = blocks,
                                        fallbackReason = lastErrorMessage ?: "온디바이스 OCR로 텍스트를 추출했습니다."
                                    )
                                )
                            }
                            return@launch
                        }
                    }
                }
            }

            _uiState.update {
                it.copy(
                    scanState = ScanState.OcrChipSelection(
                        blocks = lastOcrBlocks.orEmpty(),
                        fallbackReason = lastErrorMessage ?: "설정된 AI 표지 인식 API 키가 없습니다."
                    )
                )
            }
        }
    }

    fun searchFromOcrChips(selectedBlocks: List<String>) {
        viewModelScope.launch {
            val refined = queryRefiner.refine(selectedBlocks)
            if (refined.isNotBlank()) {
                searchCandidates(refined, author = null)
            }
        }
    }

    fun searchCandidatesManually(queryText: String) {
        val trimmed = queryText.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            searchCandidates(trimmed, author = null)
        }
    }

    private suspend fun searchCandidates(title: String, author: String?) {
        _uiState.update { it.copy(scanState = ScanState.SearchingCandidates(title)) }
        bookLookupDataSource.searchByQuery(title = title, author = author, limit = 10).fold(
            onSuccess = { items ->
                _uiState.update {
                    it.copy(scanState = ScanState.Candidates(queryText = title, items = items))
                }
            },
            onFailure = { error ->
                _uiState.update {
                    it.copy(
                        scanState = ScanState.Error(
                            isbn13 = null,
                            message = error.message ?: "도서 검색에 실패했습니다."
                        )
                    )
                }
            }
        )
    }

    fun selectCandidate(metadata: BookMetadata) {
        val isbn = metadata.isbn13?.takeIf { it.isNotBlank() }
        if (isbn != null) {
            viewModelScope.launch {
                val duplicate = bookRepository.findDuplicateByIsbn13(isbn)
                if (duplicate != null) {
                    _uiState.update { it.copy(scanState = ScanState.Duplicate(duplicate)) }
                    return@launch
                }
                pendingBookPrefill.value = metadata
                _effects.send(ScannerUiEffect.NavigateToEditor(isbn))
                resetToScanning()
            }
        } else {
            pendingBookPrefill.value = metadata
            viewModelScope.launch {
                _effects.send(ScannerUiEffect.NavigateToEditor(null))
                resetToScanning()
            }
        }
    }

    fun startNewSessionForDuplicate(bookId: Long) {
        viewModelScope.launch {
            bookRepository.startNewSession(bookId)
            _effects.send(ScannerUiEffect.NavigateToDetail(bookId))
        }
    }

    fun resetToScanning() {
        lastCandidateIsbn = null
        lastCandidateCount = 0
        lastCandidateTimestampMs = 0L
        _uiState.update {
            it.copy(scanState = if (it.hasCameraPermission) ScanState.Scanning else ScanState.Idle)
        }
    }
}
