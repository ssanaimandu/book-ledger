package com.bookledger.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.repository.StatsRepository
import com.bookledger.domain.logic.LogicalDateProvider
import com.bookledger.domain.model.CategoryShareMode
import com.bookledger.domain.model.StatsPeriod
import com.bookledger.domain.model.StatsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val isLoading: Boolean = true
)

class StatsViewModel(
    private val statsRepository: StatsRepository,
    private val userPreferences: UserPreferencesRepository,
    private val logicalDateProvider: LogicalDateProvider
) : ViewModel() {

    private val _uiState = MutableStateFlow(StatsUiState())
    val uiState: StateFlow<StatsUiState> = _uiState.asStateFlow()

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
        _uiState.update {
            it.copy(period = nextPeriod, canGoNext = nextPeriod.canGoNext(today))
        }
        refresh()
    }

    fun previousPeriod() {
        val state = _uiState.value
        val prev = state.period.previous()
        _uiState.update { it.copy(period = prev, canGoNext = prev.canGoNext(state.logicalToday)) }
        refresh()
    }

    fun nextPeriod() {
        val state = _uiState.value
        if (!state.period.canGoNext(state.logicalToday)) return
        val next = state.period.next()
        _uiState.update { it.copy(period = next, canGoNext = next.canGoNext(state.logicalToday)) }
        refresh()
    }

    fun selectCategoryMode(mode: CategoryShareMode) {
        _uiState.update { it.copy(categoryMode = mode) }
        refresh()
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
