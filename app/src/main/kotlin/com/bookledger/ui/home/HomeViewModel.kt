package com.bookledger.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.LogMutationResult
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.LibraryBookItem
import com.bookledger.domain.model.LibrarySortOption
import com.bookledger.domain.model.LibraryViewMode
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class HomeUiState(
    val books: List<LibraryBookItem> = emptyList(),
    val selectedStatus: SessionStatus? = null,
    val selectedOwnership: OwnershipType? = null,
    val availableShelves: List<String> = emptyList(),
    val selectedShelf: String? = null,
    val availableTags: List<String> = emptyList(),
    val recommendedTags: List<String> = emptyList(),
    val selectedTag: String? = null,
    val searchQuery: String = "",
    val sortOption: LibrarySortOption = LibrarySortOption.RECENT_LOG,
    val viewMode: LibraryViewMode = LibraryViewMode.LIST,
    val isSelectionMode: Boolean = false,
    val selectedBookIds: Set<Long> = emptySet(),
    val logicalToday: LocalDate = LocalDate.now(),
    val quickLogTarget: LibraryBookItem? = null,
    val quickLogError: String? = null,
    val isLoading: Boolean = true
)

sealed interface HomeUiEffect {
    data class ShowSnackbar(val message: String) : HomeUiEffect
    data class PromptMarkDone(val sessionId: Long, val title: String, val date: String) : HomeUiEffect
    data class PromptUpdateTotalPages(val bookId: Long, val suggestedTotalPages: Int) : HomeUiEffect
}

private data class HomeFilterState(
    val status: SessionStatus? = null,
    val ownership: OwnershipType? = null,
    val shelf: String? = null,
    val tag: String? = null,
    val query: String = "",
    val sort: LibrarySortOption = LibrarySortOption.RECENT_LOG
)

private data class HomeSelectionState(
    val isSelectionMode: Boolean = false,
    val selectedBookIds: Set<Long> = emptySet()
)

class HomeViewModel(
    private val bookRepository: BookRepository,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider,
    private val onShelfChanged: (suspend () -> Unit)? = null
) : ViewModel() {

    private val filterState = MutableStateFlow(HomeFilterState())
    private val selectionState = MutableStateFlow(HomeSelectionState())
    private val quickLogTarget = MutableStateFlow<LibraryBookItem?>(null)
    private val quickLogError = MutableStateFlow<String?>(null)

    private val _effects = Channel<HomeUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val uiState: StateFlow<HomeUiState> = combine(
        bookRepository.observeLibraryItems(),
        filterState,
        userPreferences.libraryViewMode,
        selectionState,
        userPreferences.dayCutoffHour,
        quickLogTarget,
        quickLogError
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allItems = values[0] as List<LibraryBookItem>
        val filters = values[1] as HomeFilterState
        val viewMode = values[2] as LibraryViewMode
        val selection = values[3] as HomeSelectionState
        val cutoff = values[4] as Int
        val target = values[5] as LibraryBookItem?
        val logErr = values[6] as String?

        val availableTags = allItems.flatMap { it.book.tags }.distinct().sorted()
        val recommendedTags = BookTagHelper.recommendTags(
            books = allItems.map { it.book },
            existingTags = availableTags
        )
        val effectiveTag = filters.tag?.takeIf { it.isNotBlank() }
        val availableShelves = allItems.mapNotNull { it.book.shelfName?.takeIf { s -> s.isNotBlank() } }.distinct().sorted()
        val effectiveShelf = filters.shelf?.takeIf { it in availableShelves }

        val filtered = allItems
            .filter { filters.status == null || it.latestSession.status == filters.status }
            .filter { filters.ownership == null || it.book.ownershipType == filters.ownership }
            .filter { effectiveShelf == null || it.book.shelfName == effectiveShelf }
            .filter { effectiveTag == null || effectiveTag in it.book.tags }
            .filter { item ->
                val q = filters.query.trim()
                q.isEmpty() ||
                    item.book.title.contains(q, ignoreCase = true) ||
                    item.book.author.contains(q, ignoreCase = true) ||
                    item.book.tags.any { it.contains(q, ignoreCase = true) } ||
                    (item.book.shelfName?.contains(q, ignoreCase = true) == true) ||
                    (item.book.lentTo?.contains(q, ignoreCase = true) == true)
            }

        val sorted = when (filters.sort) {
            LibrarySortOption.RECENT_LOG -> filtered.sortedWith(
                compareByDescending<LibraryBookItem> { it.lastReadDate ?: "" }
                    .thenByDescending { it.book.updatedAt }
            )
            LibrarySortOption.RECENT_REGISTERED -> filtered.sortedByDescending { it.book.createdAt }
            LibrarySortOption.TITLE -> filtered.sortedBy { it.book.title.lowercase() }
            LibrarySortOption.PROGRESS -> filtered.sortedByDescending { item ->
                if (item.book.totalPages > 0) {
                    item.latestSession.currentPage.toFloat() / item.book.totalPages.toFloat()
                } else {
                    -1f
                }
            }
            LibrarySortOption.RATING -> filtered.sortedWith(
                compareByDescending<LibraryBookItem> { it.book.rating }
                    .thenByDescending { it.book.updatedAt }
            )
            LibrarySortOption.AUTHOR -> filtered.sortedWith(
                compareBy<LibraryBookItem> { it.book.author.lowercase() }
                    .thenBy { it.book.title.lowercase() }
            )
            LibrarySortOption.DUE_DATE -> filtered.sortedWith(
                compareBy<LibraryBookItem> { it.book.dueDate.isNullOrBlank() }
                    .thenBy { it.book.dueDate ?: "9999-12-31" }
                    .thenByDescending { it.book.updatedAt }
            )
            LibrarySortOption.PAGES_DESC -> filtered.sortedWith(
                compareByDescending<LibraryBookItem> { it.book.totalPages }
                    .thenByDescending { it.book.updatedAt }
            )
        }

        val visibleIds = sorted.map { it.book.id }.toSet()
        val sanitizedSelection = selection.selectedBookIds.intersect(visibleIds)

        HomeUiState(
            books = sorted,
            selectedStatus = filters.status,
            selectedOwnership = filters.ownership,
            availableShelves = availableShelves,
            selectedShelf = effectiveShelf,
            availableTags = availableTags,
            recommendedTags = recommendedTags,
            selectedTag = effectiveTag,
            searchQuery = filters.query,
            sortOption = filters.sort,
            viewMode = viewMode,
            isSelectionMode = selection.isSelectionMode,
            selectedBookIds = sanitizedSelection,
            logicalToday = logicalDateProvider.currentLogicalDate(cutoff),
            quickLogTarget = target,
            quickLogError = logErr,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    fun onStatusFilterChange(status: SessionStatus?) {
        filterState.value = filterState.value.copy(status = status)
    }

    fun onOwnershipFilterChange(ownership: OwnershipType?) {
        val current = filterState.value.ownership
        filterState.value = filterState.value.copy(ownership = if (current == ownership) null else ownership)
    }

    fun onShelfFilterChange(shelf: String?) {
        val current = filterState.value.shelf
        filterState.value = filterState.value.copy(shelf = if (current == shelf) null else shelf)
    }

    fun onTagFilterChange(tag: String?) {
        val current = filterState.value.tag
        filterState.value = filterState.value.copy(tag = if (current == tag) null else tag)
    }

    fun onSearchQueryChange(query: String) {
        filterState.value = filterState.value.copy(query = query)
    }

    fun onSortOptionChange(option: LibrarySortOption) {
        filterState.value = filterState.value.copy(sort = option)
    }

    fun toggleViewMode() {
        val next = if (uiState.value.viewMode == LibraryViewMode.LIST) {
            LibraryViewMode.GRID
        } else {
            LibraryViewMode.LIST
        }
        viewModelScope.launch {
            userPreferences.setLibraryViewMode(next)
        }
    }

    fun enterSelectionMode(initialBookId: Long? = null) {
        selectionState.value = HomeSelectionState(
            isSelectionMode = true,
            selectedBookIds = initialBookId?.let(::setOf) ?: emptySet()
        )
    }

    fun toggleBookSelection(bookId: Long) {
        val current = selectionState.value
        val nextIds = if (bookId in current.selectedBookIds) {
            current.selectedBookIds - bookId
        } else {
            current.selectedBookIds + bookId
        }
        selectionState.value = current.copy(
            isSelectionMode = true,
            selectedBookIds = nextIds
        )
    }

    fun selectAllVisible() {
        val allVisible = uiState.value.books.map { it.book.id }.toSet()
        val current = selectionState.value.selectedBookIds
        val next = if (current.size == allVisible.size && allVisible.isNotEmpty()) emptySet() else allVisible
        selectionState.value = HomeSelectionState(isSelectionMode = true, selectedBookIds = next)
    }

    fun exitSelectionMode() {
        selectionState.value = HomeSelectionState()
    }

    fun bulkAddTag(tag: String) {
        val ids = uiState.value.selectedBookIds
        if (ids.isEmpty() || tag.isBlank()) return
        viewModelScope.launch {
            val count = bookRepository.bulkAddTag(ids, tag)
            exitSelectionMode()
            _effects.send(HomeUiEffect.ShowSnackbar("선택한 도서 ${count}권에 '#${tag.trim().removePrefix("#")}' 태그를 추가했습니다."))
        }
    }

    fun bulkSetShelfName(shelfName: String?) {
        val ids = uiState.value.selectedBookIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val count = bookRepository.bulkSetShelfName(ids, shelfName)
            exitSelectionMode()
            val label = shelfName?.trim()?.takeIf { it.isNotEmpty() }
            val msg = if (label != null) {
                "도서 ${count}권을 '$label' 책장으로 이동했습니다."
            } else {
                "도서 ${count}권의 책장 지정을 해제했습니다."
            }
            _effects.send(HomeUiEffect.ShowSnackbar(msg))
        }
    }

    fun bulkSetOwnershipType(ownershipType: OwnershipType) {
        val ids = uiState.value.selectedBookIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val count = bookRepository.bulkSetOwnershipType(ids, ownershipType)
            exitSelectionMode()
            _effects.send(HomeUiEffect.ShowSnackbar("도서 ${count}권의 소장 형태를 '${ownershipType.displayName}'(으)로 변경했습니다."))
        }
    }

    fun bulkChangeStatus(status: SessionStatus) {
        val ids = uiState.value.selectedBookIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val cutoff = userPreferences.getDayCutoffHour()
            val today = logicalDateProvider.currentLogicalDate(cutoff).toString()
            val count = bookRepository.bulkChangeStatus(ids, status, today)
            exitSelectionMode()
            _effects.send(HomeUiEffect.ShowSnackbar("도서 ${count}권의 독서 상태를 변경했습니다."))
        }
    }

    fun bulkDeleteSelected() {
        val ids = uiState.value.selectedBookIds
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val count = bookRepository.bulkDeleteBooks(ids)
            exitSelectionMode()
            onShelfChanged?.let { sync -> launch { sync() } }
            _effects.send(HomeUiEffect.ShowSnackbar("선택한 도서 ${count}권을 삭제했습니다."))
        }
    }

    fun openQuickLog(item: LibraryBookItem) {
        quickLogError.value = null
        quickLogTarget.value = item
    }

    fun dismissQuickLog() {
        quickLogError.value = null
        quickLogTarget.value = null
    }

    fun submitQuickLog(mode: EntryMode, value: Int, readDate: String) {
        val target = quickLogTarget.value ?: return
        viewModelScope.launch {
            when (val result = bookRepository.addLog(target.latestSession.id, mode, value, readDate)) {
                is LogMutationResult.Success -> {
                    quickLogTarget.value = null
                    quickLogError.value = null
                    _effects.send(HomeUiEffect.ShowSnackbar("독서 기록을 저장했습니다."))
                    if (result.exceedsTotalPages) {
                        _effects.send(HomeUiEffect.PromptUpdateTotalPages(target.book.id, value))
                    } else if (result.reachedTotalPages && target.latestSession.status != SessionStatus.DONE) {
                        _effects.send(HomeUiEffect.PromptMarkDone(target.latestSession.id, target.book.title, readDate))
                    }
                }
                is LogMutationResult.InversionConflict -> {
                    quickLogError.value =
                        "역전 충돌: 직전 페이지(${result.previousEndPage}p)보다 큰 값을 입력하거나 상세 화면에서 직전 로그를 수정하세요."
                }
                is LogMutationResult.Error -> {
                    quickLogError.value = result.message
                }
            }
        }
    }

    fun markSessionDone(sessionId: Long, date: String) {
        viewModelScope.launch {
            val cutoff = userPreferences.getDayCutoffHour()
            val targetDate = date.ifBlank { logicalDateProvider.currentLogicalDate(cutoff).toString() }
            bookRepository.changeSessionStatus(sessionId, SessionStatus.DONE, targetDate)
            _effects.send(HomeUiEffect.ShowSnackbar("완독으로 처리했습니다."))
        }
    }

    fun updateBookTotalPages(bookId: Long, newTotalPages: Int) {
        viewModelScope.launch {
            bookRepository.updateTotalPages(bookId, newTotalPages)
            _effects.send(HomeUiEffect.ShowSnackbar("총 페이지를 ${newTotalPages}p로 업데이트했습니다."))
        }
    }
}
