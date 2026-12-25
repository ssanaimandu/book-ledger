package com.bookledger.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.LogMutationResult
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.LibraryBookItem
import com.bookledger.domain.model.LibrarySortOption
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
    val availableTags: List<String> = emptyList(),
    val selectedTag: String? = null,
    val searchQuery: String = "",
    val sortOption: LibrarySortOption = LibrarySortOption.RECENT_LOG,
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

class HomeViewModel(
    private val bookRepository: BookRepository,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider
) : ViewModel() {

    private val selectedStatus = MutableStateFlow<SessionStatus?>(null)
    private val selectedTag = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private val sortOption = MutableStateFlow(LibrarySortOption.RECENT_LOG)
    private val quickLogTarget = MutableStateFlow<LibraryBookItem?>(null)
    private val quickLogError = MutableStateFlow<String?>(null)

    private val _effects = Channel<HomeUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    val uiState: StateFlow<HomeUiState> = combine(
        bookRepository.observeLibraryItems(),
        selectedStatus,
        selectedTag,
        searchQuery,
        sortOption,
        userPreferences.dayCutoffHour,
        quickLogTarget,
        quickLogError
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allItems = values[0] as List<LibraryBookItem>
        val status = values[1] as SessionStatus?
        val tag = values[2] as String?
        val query = values[3] as String
        val sort = values[4] as LibrarySortOption
        val cutoff = values[5] as Int
        val target = values[6] as LibraryBookItem?
        val logErr = values[7] as String?

        val availableTags = allItems.flatMap { it.book.tags }.distinct().sorted()
        val effectiveTag = tag?.takeIf { it in availableTags }

        val filtered = allItems
            .filter { status == null || it.latestSession.status == status }
            .filter { effectiveTag == null || effectiveTag in it.book.tags }
            .filter { item ->
                val q = query.trim()
                q.isEmpty() ||
                    item.book.title.contains(q, ignoreCase = true) ||
                    item.book.author.contains(q, ignoreCase = true) ||
                    item.book.tags.any { it.contains(q, ignoreCase = true) }
            }

        val sorted = when (sort) {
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
        }

        HomeUiState(
            books = sorted,
            selectedStatus = status,
            availableTags = availableTags,
            selectedTag = effectiveTag,
            searchQuery = query,
            sortOption = sort,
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
        selectedStatus.value = status
    }

    fun onTagFilterChange(tag: String?) {
        selectedTag.value = if (selectedTag.value == tag) null else tag
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun onSortOptionChange(option: LibrarySortOption) {
        sortOption.value = option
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
