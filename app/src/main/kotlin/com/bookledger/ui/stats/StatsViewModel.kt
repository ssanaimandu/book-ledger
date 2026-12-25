package com.bookledger.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.data.remote.homeserver.MonthlyReportRequestDto
import com.bookledger.data.remote.homeserver.MonthlyReportResponseDto
import com.bookledger.data.repository.BookRepository
import com.bookledger.data.repository.StatsRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.CategoryShareMode
import com.bookledger.domain.model.SessionStatus
import com.bookledger.domain.model.StatsPeriod
import com.bookledger.domain.model.StatsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

data class StatsUiState(
    val period: StatsPeriod = StatsPeriod.Monthly(YearMonth.now()),
    val logicalToday: LocalDate = LocalDate.now(),
    val canGoNext: Boolean = false,
    val categoryMode: CategoryShareMode = CategoryShareMode.BY_PAGES,
    val snapshot: StatsSnapshot? = null,
    val isLoading: Boolean = true,
    val monthlyReport: MonthlyReportResponseDto? = null,
    val isGeneratingReport: Boolean = false,
    val reportError: String? = null
)

class StatsViewModel(
    private val statsRepository: StatsRepository,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider,
    private val homeServerClient: HomeServerClient? = null,
    private val bookRepository: BookRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(StatsUiState())
    val uiState: StateFlow<StatsUiState> = _uiState.asStateFlow()

    // In-memory cache per YYYY-MM to minimize LLM calls
    private val reportCache = mutableMapOf<String, MonthlyReportResponseDto>()

    init {
        viewModelScope.launch {
            val cutoff = userPreferences.getDayCutoffHour()
            val today = logicalDateProvider.currentLogicalDate(cutoff)
            _uiState.update {
                it.copy(
                    logicalToday = today,
                    period = StatsPeriod.Monthly(YearMonth.from(today)),
                    canGoNext = false
                )
            }
            refresh()
        }
    }

    fun selectPeriodType(type: PeriodType) {
        val today = _uiState.value.logicalToday
        val nextPeriod = when (type) {
            PeriodType.WEEKLY -> StatsPeriod.Weekly.containing(today)
            PeriodType.MONTHLY -> StatsPeriod.Monthly(YearMonth.from(today))
            PeriodType.YEARLY -> StatsPeriod.Yearly(today.year)
        }
        val cached = (nextPeriod as? StatsPeriod.Monthly)?.let { reportCache[it.yearMonth.toString()] }
        _uiState.update {
            it.copy(
                period = nextPeriod,
                canGoNext = nextPeriod.canGoNext(today),
                monthlyReport = cached,
                reportError = null
            )
        }
        refresh()
    }

    fun previousPeriod() {
        val state = _uiState.value
        val prev = state.period.previous()
        val cached = (prev as? StatsPeriod.Monthly)?.let { reportCache[it.yearMonth.toString()] }
        _uiState.update {
            it.copy(
                period = prev,
                canGoNext = prev.canGoNext(state.logicalToday),
                monthlyReport = cached,
                reportError = null
            )
        }
        refresh()
    }

    fun nextPeriod() {
        val state = _uiState.value
        if (!state.period.canGoNext(state.logicalToday)) return
        val next = state.period.next()
        val cached = (next as? StatsPeriod.Monthly)?.let { reportCache[it.yearMonth.toString()] }
        _uiState.update {
            it.copy(
                period = next,
                canGoNext = next.canGoNext(state.logicalToday),
                monthlyReport = cached,
                reportError = null
            )
        }
        refresh()
    }

    fun selectCategoryMode(mode: CategoryShareMode) {
        _uiState.update { it.copy(categoryMode = mode) }
        refresh()
    }

    fun generateMonthlyReport(forceRefresh: Boolean = false) {
        val client = homeServerClient ?: return
        val monthly = _uiState.value.period as? StatsPeriod.Monthly ?: return
        val ym = monthly.yearMonth.toString()

        if (!forceRefresh && reportCache.containsKey(ym)) {
            _uiState.update { it.copy(monthlyReport = reportCache[ym], reportError = null) }
            return
        }

        val snapshot = _uiState.value.snapshot ?: return
        _uiState.update { it.copy(isGeneratingReport = true, reportError = null) }

        viewModelScope.launch {
            val allItems = runCatching { bookRepository?.observeLibraryItems()?.first().orEmpty() }
                .getOrDefault(emptyList())
            val completedTitles = allItems
                .filter { it.latestSession.status == SessionStatus.DONE && (it.latestSession.finishedDate?.startsWith(ym) == true) }
                .map { it.book.title }
                .take(15)
            val readingTitles = allItems
                .filter { it.latestSession.status == SessionStatus.READING }
                .map { it.book.title }
                .take(10)
            val topCats = snapshot.categoryShares.sortedByDescending { it.value }.map { it.category }.take(5)

            val request = MonthlyReportRequestDto(
                yearMonth = ym,
                totalPages = snapshot.summary.totalPages,
                completedCount = snapshot.summary.completedCount,
                activeDays = snapshot.summary.activeDays,
                streakDays = snapshot.summary.streakDays,
                topCategories = topCats,
                completedBooks = completedTitles,
                readingBooks = readingTitles,
                forceRefresh = forceRefresh
            )

            client.generateMonthlyReport(request).fold(
                onSuccess = { report ->
                    reportCache[ym] = report
                    _uiState.update {
                        it.copy(
                            monthlyReport = report,
                            isGeneratingReport = false,
                            reportError = null
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isGeneratingReport = false,
                            reportError = error.message ?: "AI 독서 결산 생성에 실패했습니다."
                        )
                    }
                }
            )
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val cutoff = userPreferences.getDayCutoffHour()
            val today = logicalDateProvider.currentLogicalDate(cutoff)
            val state = _uiState.value
            val snapshot = statsRepository.loadStats(
                period = state.period,
                logicalToday = today,
                categoryMode = state.categoryMode
            )
            _uiState.update {
                it.copy(
                    logicalToday = today,
                    canGoNext = state.period.canGoNext(today),
                    snapshot = snapshot,
                    isLoading = false
                )
            }
        }
    }

    enum class PeriodType { WEEKLY, MONTHLY, YEARLY }
}
