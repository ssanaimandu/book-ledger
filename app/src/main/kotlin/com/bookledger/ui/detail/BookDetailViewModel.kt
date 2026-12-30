package com.bookledger.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.file.CoverImageManager
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.notification.DueDateAlarmScheduler
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.LogMutationResult
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.logic.UrlValidator
import com.bookledger.domain.model.Book
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookNote
import com.bookledger.domain.model.BookNotePhotoHelper
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.ReadingLog
import com.bookledger.domain.model.ReadingSession
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

data class BookDetailUiState(
    val book: Book? = null,
    val links: List<BookLink> = emptyList(),
    val notes: List<BookNote> = emptyList(),
    val sessions: List<ReadingSession> = emptyList(),
    val selectedSession: ReadingSession? = null,
    val logs: List<ReadingLog> = emptyList(),
    val totalDeltaPages: Int = 0,
    val logicalToday: LocalDate = LocalDate.now(),
    val showQuickLogSheet: Boolean = false,
    val editingLog: ReadingLog? = null,
    val logError: String? = null
)

sealed interface BookDetailUiEffect {
    data class OpenExternalUrl(val url: String) : BookDetailUiEffect
    data class ShowSnackbar(val message: String) : BookDetailUiEffect
    data class ShowUndoDeleteSnackbar(val deletedLog: ReadingLog) : BookDetailUiEffect
    data class PromptUpdateTotalPages(val suggestedTotalPages: Int) : BookDetailUiEffect
    data class PromptMarkDone(val sessionId: Long, val date: String) : BookDetailUiEffect
    data object BookDeleted : BookDetailUiEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModel(
    private val bookId: Long,
    private val bookRepository: BookRepository,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider,
    private val coverImageManager: CoverImageManager? = null,
    private val dueDateAlarmScheduler: DueDateAlarmScheduler? = null,
    private val onShelfChanged: (suspend () -> Unit)? = null
) : ViewModel() {

    private val selectedSessionId = MutableStateFlow<Long?>(null)
    private val showQuickLogSheet = MutableStateFlow(false)
    private val editingLog = MutableStateFlow<ReadingLog?>(null)
    private val logError = MutableStateFlow<String?>(null)

    private val _effects = Channel<BookDetailUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private val sessionsFlow = bookRepository.observeSessions(bookId)

    private val logsFlow = combine(sessionsFlow, selectedSessionId) { sessions, selectedId ->
        sessions.firstOrNull { it.id == selectedId } ?: sessions.firstOrNull()
    }.flatMapLatest { session ->
        if (session == null) flowOf(emptyList()) else bookRepository.observeLogs(session.id)
    }

    val uiState: StateFlow<BookDetailUiState> = combine(
        bookRepository.observeBook(bookId),
        bookRepository.observeBookLinks(bookId),
        bookRepository.observeNotes(bookId),
        sessionsFlow,
        logsFlow,
        userPreferences.dayCutoffHour,
        selectedSessionId,
        showQuickLogSheet,
        editingLog,
        logError
    ) { values ->
        val book = values[0] as Book?
        @Suppress("UNCHECKED_CAST")
        val links = values[1] as List<BookLink>
        @Suppress("UNCHECKED_CAST")
        val notes = values[2] as List<BookNote>
        @Suppress("UNCHECKED_CAST")
        val sessions = values[3] as List<ReadingSession>
        @Suppress("UNCHECKED_CAST")
        val logs = values[4] as List<ReadingLog>
        val cutoff = values[5] as Int
        val selId = values[6] as Long?
        val showSheet = values[7] as Boolean
        val editTarget = values[8] as ReadingLog?
        val err = values[9] as String?

        val selectedSession = sessions.firstOrNull { it.id == selId } ?: sessions.firstOrNull()
        BookDetailUiState(
            book = book,
            links = links,
            notes = notes,
            sessions = sessions,
            selectedSession = selectedSession,
            logs = logs,
            totalDeltaPages = logs.sumOf { it.deltaPages },
            logicalToday = logicalDateProvider.currentLogicalDate(cutoff),
            showQuickLogSheet = showSheet,
            editingLog = editTarget,
            logError = err
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BookDetailUiState()
    )

    fun selectSession(sessionId: Long) {
        selectedSessionId.value = sessionId
    }

    fun openAddLogSheet() {
        editingLog.value = null
        logError.value = null
        showQuickLogSheet.value = true
    }

    fun openEditLogSheet(log: ReadingLog) {
        editingLog.value = log
        logError.value = null
        showQuickLogSheet.value = true
    }

    fun dismissLogSheet() {
        showQuickLogSheet.value = false
        editingLog.value = null
        logError.value = null
    }

    fun submitLog(mode: EntryMode, value: Int, readDate: String) {
        val session = uiState.value.selectedSession ?: return
        val existing = editingLog.value
        viewModelScope.launch {
            val result = if (existing == null) {
                bookRepository.addLog(session.id, mode, value, readDate)
            } else {
                bookRepository.updateLog(existing.id, value, readDate)
            }
            when (result) {
                is LogMutationResult.Success -> {
                    dismissLogSheet()
                    _effects.send(BookDetailUiEffect.ShowSnackbar(if (existing == null) "기록을 저장했습니다." else "기록을 수정했습니다."))
                    if (result.exceedsTotalPages) {
                        _effects.send(BookDetailUiEffect.PromptUpdateTotalPages(value))
                    } else if (result.reachedTotalPages && session.status != SessionStatus.DONE) {
                        _effects.send(BookDetailUiEffect.PromptMarkDone(session.id, readDate))
                    }
                }
                is LogMutationResult.InversionConflict -> {
                    logError.value = "역전 충돌: 직전 페이지(${result.previousEndPage}p)보다 큰 값을 입력하세요."
                }
                is LogMutationResult.Error -> {
                    logError.value = result.message
                }
            }
        }
    }

    fun deleteLog(log: ReadingLog) {
        viewModelScope.launch {
            when (val result = bookRepository.deleteLog(log.id)) {
                is LogMutationResult.Success -> {
                    _effects.send(BookDetailUiEffect.ShowUndoDeleteSnackbar(log))
                }
                is LogMutationResult.InversionConflict -> {
                    _effects.send(BookDetailUiEffect.ShowSnackbar("삭제 시 역전이 발생하여 취소되었습니다."))
                }
                is LogMutationResult.Error -> {
                    _effects.send(BookDetailUiEffect.ShowSnackbar(result.message))
                }
            }
        }
    }

    fun undoDeleteLog(log: ReadingLog) {
        viewModelScope.launch {
            bookRepository.restoreDeletedLog(log)
        }
    }

    fun changeStatus(targetStatus: SessionStatus, recordRemainingPages: Boolean = false) {
        val session = uiState.value.selectedSession ?: return
        viewModelScope.launch {
            val today = uiState.value.logicalToday.toString()
            bookRepository.changeSessionStatus(session.id, targetStatus, today, recordRemainingPages)
                .fold(
                    onSuccess = {
                        _effects.send(BookDetailUiEffect.ShowSnackbar("상태가 변경되었습니다."))
                    },
                    onFailure = { error ->
                        _effects.send(BookDetailUiEffect.ShowSnackbar(error.message ?: "상태 변경 실패"))
                    }
                )
        }
    }

    fun startNewSession() {
        viewModelScope.launch {
            bookRepository.startNewSession(bookId).fold(
                onSuccess = { newId ->
                    selectedSessionId.value = newId
                    _effects.send(BookDetailUiEffect.ShowSnackbar("새 회독을 시작했습니다."))
                },
                onFailure = { error ->
                    _effects.send(BookDetailUiEffect.ShowSnackbar(error.message ?: "새 회독 시작 실패"))
                }
            )
        }
    }

    fun updateTotalPages(newTotalPages: Int) {
        viewModelScope.launch {
            bookRepository.updateTotalPages(bookId, newTotalPages)
            _effects.send(BookDetailUiEffect.ShowSnackbar("총 페이지를 ${newTotalPages}p로 업데이트했습니다."))
        }
    }

    fun updateRating(rating: Float) {
        viewModelScope.launch {
            bookRepository.updateRating(bookId, rating)
        }
    }

    fun openLink(url: String) {
        viewModelScope.launch {
            if (UrlValidator.isValidWebUrl(url)) {
                _effects.send(BookDetailUiEffect.OpenExternalUrl(url))
            } else {
                _effects.send(BookDetailUiEffect.ShowSnackbar("안전하지 않거나 잘못된 URL입니다."))
            }
        }
    }

    fun deleteBook() {
        viewModelScope.launch {
            dueDateAlarmScheduler?.cancelForBook(bookId)
            bookRepository.deleteBook(bookId)
            onShelfChanged?.let { sync -> launch { sync() } }
            _effects.send(BookDetailUiEffect.BookDeleted)
        }
    }

    fun addNote(
        pageNumber: Int?,
        quoteText: String,
        memoText: String?,
        photoBytesList: List<ByteArray> = emptyList()
    ) {
        if (quoteText.isBlank() && memoText.isNullOrBlank() && photoBytesList.isEmpty()) {
            viewModelScope.launch {
                _effects.send(BookDetailUiEffect.ShowSnackbar("사진, 문장 또는 메모 중 하나 이상 입력해 주세요."))
            }
            return
        }
        viewModelScope.launch {
            runCatching {
                val noteUuid = UUID.randomUUID().toString()
                val savedPaths = if (photoBytesList.isNotEmpty() && coverImageManager != null) {
                    photoBytesList.mapIndexedNotNull { idx, bytes ->
                        coverImageManager.saveNotePhotoFromBytes("${noteUuid}_$idx", bytes)
                    }
                } else {
                    emptyList()
                }
                bookRepository.addNote(
                    bookId = bookId,
                    pageNumber = pageNumber,
                    quoteText = quoteText,
                    memoText = memoText,
                    photoLocalPath = BookNotePhotoHelper.encode(savedPaths),
                    noteUuid = noteUuid
                )
            }.fold(
                onSuccess = {
                    _effects.send(BookDetailUiEffect.ShowSnackbar("하이라이트/메모를 저장했습니다."))
                },
                onFailure = { error ->
                    _effects.send(BookDetailUiEffect.ShowSnackbar(error.message ?: "메모 저장 실패"))
                }
            )
        }
    }

    fun deleteNote(noteId: Long) {
        viewModelScope.launch {
            bookRepository.deleteNote(noteId)
            _effects.send(BookDetailUiEffect.ShowSnackbar("메모를 삭제했습니다."))
        }
    }
}
