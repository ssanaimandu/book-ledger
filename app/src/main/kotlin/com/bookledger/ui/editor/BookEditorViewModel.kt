package com.bookledger.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.notification.DueDateAlarmScheduler
import com.bookledger.data.remote.cover.CoverResolver
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.logic.IsbnNormalizer
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.logic.UrlValidator
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class EditableLinkItem(
    val uuid: String = UUID.randomUUID().toString(),
    val label: String = "",
    val url: String = "",
    val isPrimary: Boolean = false
)

data class BookEditorUiState(
    val isEditing: Boolean = false,
    val isbnInput: String = "",
    val title: String = "",
    val subtitle: String = "",
    val author: String = "",
    val publisher: String = "",
    val pubYear: String = "",
    val rawCategory: String? = null,
    val categoryL1: String = "미분류",
    val categoryL2: String = "",
    val totalPages: String = "",
    val coverUrl: String? = null,
    val coverLocalPath: String? = null,
    val customCoverBytes: ByteArray? = null,
    val clearCoverLocalPath: Boolean = false,
    val tags: List<String> = emptyList(),
    val dueDate: String = "",
    val ownershipType: OwnershipType = OwnershipType.OWNED_PAPER,
    val lentTo: String = "",
    val shelfName: String = "",
    val rating: Float = 0f,
    val source: BookSource = BookSource.MANUAL,
    val initialStatus: SessionStatus = SessionStatus.READING,
    val links: List<EditableLinkItem> = emptyList(),
    val isLookingUp: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null
)

sealed interface BookEditorUiEffect {
    data class ShowSnackbar(val message: String) : BookEditorUiEffect
    data class Saved(val bookId: Long) : BookEditorUiEffect
    data class DuplicateFound(val bookId: Long, val title: String) : BookEditorUiEffect
}

class BookEditorViewModel(
    private val bookRepository: BookRepository,
    private val bookLookupDataSource: BookLookupDataSource,
    private val coverResolver: CoverResolver? = null,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider,
    private val editingBookId: Long?,
    private val prefillIsbn: String?,
    private val pendingBookPrefill: MutableStateFlow<BookMetadata?>? = null,
    private val dueDateAlarmScheduler: DueDateAlarmScheduler? = null,
    private val onShelfChanged: (suspend () -> Unit)? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        BookEditorUiState(
            isEditing = editingBookId != null,
            totalPages = if (editingBookId == null) DEFAULT_TOTAL_PAGES.toString() else ""
        )
    )
    val uiState: StateFlow<BookEditorUiState> = _uiState.asStateFlow()

    private val _effects = Channel<BookEditorUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    init {
        val pending = pendingBookPrefill?.value
        if (editingBookId != null) {
            loadExistingBook(editingBookId)
        } else if (pending != null) {
            pendingBookPrefill.value = null
            applyMetadata(pending, fallbackIsbn = prefillIsbn ?: "")
        } else if (!prefillIsbn.isNullOrBlank()) {
            _uiState.update { it.copy(isbnInput = prefillIsbn) }
            lookupByIsbn(prefillIsbn)
        }
    }

    private fun applyMetadata(metadata: BookMetadata, fallbackIsbn: String) {
        val primaryLinks = if (metadata.primaryLinkUrl != null) {
            listOf(
                EditableLinkItem(
                    label = metadata.primaryLinkLabel ?: "네이버 도서",
                    url = metadata.primaryLinkUrl,
                    isPrimary = true
                )
            )
        } else {
            _uiState.value.links
        }
        _uiState.update {
            it.copy(
                isLookingUp = false,
                isbnInput = metadata.isbn13 ?: fallbackIsbn,
                title = metadata.title,
                author = metadata.author,
                publisher = metadata.publisher.orEmpty(),
                pubYear = metadata.pubYear?.toString().orEmpty(),
                rawCategory = metadata.rawCategory,
                categoryL1 = metadata.categoryL1,
                categoryL2 = metadata.categoryL2.orEmpty(),
                totalPages = (if (metadata.totalPages > 0) metadata.totalPages else DEFAULT_TOTAL_PAGES).toString(),
                coverUrl = metadata.coverUrl,
                coverLocalPath = null,
                customCoverBytes = null,
                clearCoverLocalPath = false,
                source = metadata.source,
                links = primaryLinks
            )
        }
        val isbn = metadata.isbn13 ?: fallbackIsbn
        if (metadata.coverUrl.isNullOrBlank() && isbn.isNotBlank() && coverResolver != null) {
            viewModelScope.launch {
                val resolved = coverResolver.resolveCoverUrl(isbn)
                if (resolved != null && _uiState.value.customCoverBytes == null && _uiState.value.coverUrl.isNullOrBlank()) {
                    _uiState.update { it.copy(coverUrl = resolved) }
                }
            }
        }
    }

    fun setCustomCover(bytes: ByteArray) {
        _uiState.update {
            it.copy(
                customCoverBytes = bytes,
                clearCoverLocalPath = false
            )
        }
    }

    fun clearCover() {
        _uiState.update {
            it.copy(
                coverUrl = null,
                coverLocalPath = null,
                customCoverBytes = null,
                clearCoverLocalPath = true
            )
        }
    }

    fun toggleTag(rawTag: String) {
        val tag = BookTagHelper.normalizeTag(rawTag)
        if (tag.isEmpty()) return
        _uiState.update { state ->
            val updated = if (tag in state.tags) state.tags - tag else state.tags + tag
            state.copy(tags = updated)
        }
    }

    fun addTag(rawTag: String) {
        val tag = BookTagHelper.normalizeTag(rawTag)
        if (tag.isEmpty()) return
        _uiState.update { state ->
            if (tag in state.tags) state else state.copy(tags = state.tags + tag)
        }
    }

    fun setDueDate(dateStr: String?) {
        _uiState.update { it.copy(dueDate = dateStr?.trim().orEmpty()) }
    }

    private fun loadExistingBook(bookId: Long) {
        viewModelScope.launch {
            val book = bookRepository.findBook(bookId) ?: return@launch
            val links = bookRepository.findBookLinks(bookId)
            _uiState.update {
                it.copy(
                    isEditing = true,
                    isbnInput = book.isbn13.orEmpty(),
                    title = book.title,
                    subtitle = book.subtitle.orEmpty(),
                    author = book.author,
                    publisher = book.publisher.orEmpty(),
                    pubYear = book.pubYear?.toString().orEmpty(),
                    rawCategory = book.rawCategory,
                    categoryL1 = book.categoryL1,
                    categoryL2 = book.categoryL2.orEmpty(),
                    totalPages = if (book.totalPages > 0) book.totalPages.toString() else "",
                    coverUrl = book.coverUrl,
                    coverLocalPath = book.coverLocalPath,
                    tags = book.tags,
                    dueDate = book.dueDate.orEmpty(),
                    ownershipType = book.ownershipType,
                    lentTo = book.lentTo.orEmpty(),
                    shelfName = book.shelfName.orEmpty(),
                    rating = book.rating,
                    source = book.source,
                    links = links.map { link ->
                        EditableLinkItem(
                            uuid = link.uuid,
                            label = link.label,
                            url = link.url,
                            isPrimary = link.isPrimary
                        )
                    }
                )
            }
        }
    }

    fun onFieldChange(transform: (BookEditorUiState) -> BookEditorUiState) {
        _uiState.update { transform(it).copy(errorMessage = null) }
    }

    fun addLinkRow() {
        _uiState.update {
            it.copy(links = it.links + EditableLinkItem(isPrimary = it.links.isEmpty()))
        }
    }

    fun updateLink(index: Int, label: String, url: String) {
        _uiState.update { state ->
            val updated = state.links.toMutableList()
            if (index in updated.indices) {
                updated[index] = updated[index].copy(label = label, url = url)
            }
            state.copy(links = updated, errorMessage = null)
        }
    }

    fun removeLink(index: Int) {
        _uiState.update { state ->
            val updated = state.links.filterIndexed { i, _ -> i != index }
            state.copy(links = updated)
        }
    }

    fun setPrimaryLink(index: Int) {
        _uiState.update { state ->
            val updated = state.links.mapIndexed { i, item -> item.copy(isPrimary = i == index) }
            state.copy(links = updated)
        }
    }

    fun lookupByIsbn(rawInput: String = _uiState.value.isbnInput) {
        val normalized = IsbnNormalizer.normalizeToIsbn13(rawInput)
        if (normalized == null) {
            _uiState.update { it.copy(errorMessage = "올바른 ISBN-10 또는 ISBN-13을 입력하세요.") }
            return
        }
        _uiState.update { it.copy(isbnInput = normalized, isLookingUp = true, errorMessage = null) }
        viewModelScope.launch {
            if (editingBookId == null) {
                val dup = bookRepository.findDuplicateByIsbn13(normalized)
                if (dup != null) {
                    _uiState.update { it.copy(isLookingUp = false) }
                    _effects.send(BookEditorUiEffect.DuplicateFound(dup.book.id, dup.book.title))
                    return@launch
                }
            }
            bookLookupDataSource.findByIsbn(normalized).fold(
                onSuccess = { metadata ->
                    if (metadata == null) {
                        _uiState.update { it.copy(isLookingUp = false) }
                        _effects.send(BookEditorUiEffect.ShowSnackbar("검색 결과가 없습니다. 직접 입력해 주세요."))
                    } else {
                        val primaryLinks = if (metadata.primaryLinkUrl != null) {
                            listOf(
                                EditableLinkItem(
                                    label = metadata.primaryLinkLabel ?: "링크",
                                    url = metadata.primaryLinkUrl,
                                    isPrimary = true
                                )
                            )
                        } else {
                            _uiState.value.links
                        }
                        _uiState.update {
                            it.copy(
                                isLookingUp = false,
                                isbnInput = metadata.isbn13 ?: normalized,
                                title = metadata.title,
                                author = metadata.author,
                                publisher = metadata.publisher.orEmpty(),
                                pubYear = metadata.pubYear?.toString().orEmpty(),
                                rawCategory = metadata.rawCategory,
                                categoryL1 = metadata.categoryL1,
                                categoryL2 = metadata.categoryL2.orEmpty(),
                                totalPages = if (metadata.totalPages > 0) {
                                    metadata.totalPages.toString()
                                } else if (editingBookId == null) {
                                    DEFAULT_TOTAL_PAGES.toString()
                                } else {
                                    it.totalPages
                                },
                                coverUrl = metadata.coverUrl,
                                source = metadata.source,
                                links = primaryLinks
                            )
                        }
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLookingUp = false,
                            errorMessage = error.message ?: "API 조회에 실패했습니다."
                        )
                    }
                }
            )
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.title.isBlank() || state.author.isBlank()) {
            _uiState.update { it.copy(errorMessage = "제목과 저자는 필수 입력 항목입니다.") }
            return
        }

        val normalizedIsbn = if (state.isbnInput.isBlank()) {
            null
        } else {
            IsbnNormalizer.normalizeToIsbn13(state.isbnInput) ?: run {
                _uiState.update { it.copy(errorMessage = "유효하지 않은 ISBN 형식입니다.") }
                return
            }
        }

        val nonEmptyLinks = state.links.filter { it.url.isNotBlank() }
        val invalidLink = nonEmptyLinks.firstOrNull { !UrlValidator.isValidWebUrl(it.url) }
        if (invalidLink != null) {
            _uiState.update { it.copy(errorMessage = "구매 링크는 http:// 또는 https:// 주소여야 합니다.") }
            return
        }

        val domainLinks = nonEmptyLinks.map {
            BookLink(
                uuid = it.uuid,
                bookId = editingBookId ?: 0L,
                label = it.label.ifBlank { "링크" },
                url = it.url.trim(),
                isPrimary = it.isPrimary
            )
        }
        val parsedTotalPages = state.totalPages.toIntOrNull()?.takeIf { it > 0 }
            ?: if (editingBookId == null) DEFAULT_TOTAL_PAGES else 0
        val parsedPubYear = state.pubYear.toIntOrNull()?.takeIf { it in 1000..9999 }

        _uiState.update { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            runCatching {
                if (editingBookId != null) {
                    bookRepository.updateBook(
                        bookId = editingBookId,
                        isbn13 = normalizedIsbn,
                        title = state.title,
                        subtitle = state.subtitle.ifBlank { null },
                        author = state.author,
                        publisher = state.publisher.ifBlank { null },
                        pubYear = parsedPubYear,
                        categoryL1 = state.categoryL1.ifBlank { "미분류" },
                        categoryL2 = state.categoryL2.ifBlank { null },
                        totalPages = parsedTotalPages,
                        coverUrl = state.coverUrl,
                        links = domainLinks,
                        customCoverBytes = state.customCoverBytes,
                        clearCoverLocalPath = state.clearCoverLocalPath,
                        tags = state.tags,
                        dueDate = state.dueDate.ifBlank { null },
                        updateDueDate = true,
                        ownershipType = state.ownershipType,
                        lentTo = state.lentTo.ifBlank { null },
                        updateLentTo = true,
                        shelfName = state.shelfName.ifBlank { null },
                        updateShelfName = true,
                        rating = state.rating
                    )
                    editingBookId
                } else {
                    val dup = if (normalizedIsbn != null) {
                        bookRepository.findDuplicateByIsbn13(normalizedIsbn)
                    } else {
                        bookRepository.findDuplicateByTitleAndAuthor(state.title, state.author)
                    }
                    if (dup != null) {
                        _uiState.update { it.copy(isSaving = false) }
                        _effects.send(BookEditorUiEffect.DuplicateFound(dup.book.id, dup.book.title))
                        return@launch
                    }
                    val cutoff = userPreferences.getDayCutoffHour()
                    val finishedDate = if (state.initialStatus == SessionStatus.DONE) {
                        logicalDateProvider.currentLogicalDate(cutoff).toString()
                    } else null
                    bookRepository.createBookWithInitialSession(
                        isbn13 = normalizedIsbn,
                        title = state.title,
                        subtitle = state.subtitle.ifBlank { null },
                        author = state.author,
                        publisher = state.publisher.ifBlank { null },
                        pubYear = parsedPubYear,
                        rawCategory = state.rawCategory,
                        categoryL1 = state.categoryL1.ifBlank { "미분류" },
                        categoryL2 = state.categoryL2.ifBlank { null },
                        totalPages = parsedTotalPages,
                        coverUrl = state.coverUrl,
                        source = state.source,
                        initialStatus = state.initialStatus,
                        links = domainLinks,
                        finishedDate = finishedDate,
                        customCoverBytes = state.customCoverBytes,
                        tags = state.tags,
                        dueDate = state.dueDate.ifBlank { null },
                        ownershipType = state.ownershipType,
                        lentTo = state.lentTo.ifBlank { null },
                        shelfName = state.shelfName.ifBlank { null },
                        rating = state.rating
                    )
                }
            }.fold(
                onSuccess = { savedId ->
                    dueDateAlarmScheduler?.let { scheduler ->
                        val savedBook = bookRepository.findBook(savedId)
                        if (savedBook != null) {
                            val alarmSettings = userPreferences.getDueDateAlarmSettings()
                            scheduler.scheduleForBook(savedBook, alarmSettings)
                        }
                    }
                    onShelfChanged?.let { sync -> launch { sync() } }
                    _uiState.update { it.copy(isSaving = false) }
                    _effects.send(BookEditorUiEffect.Saved(savedId))
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = error.message ?: "저장 중 오류가 발생했습니다."
                        )
                    }
                }
            )
        }
    }

    companion object {
        const val DEFAULT_TOTAL_PAGES = 999
    }
}
