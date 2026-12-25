package com.bookledger.domain.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

sealed interface StatsPeriod {
    val startDate: LocalDate
    val endDate: LocalDate
    fun previous(): StatsPeriod
    fun next(): StatsPeriod
    fun canGoNext(logicalToday: LocalDate): Boolean = !next().startDate.isAfter(logicalToday)

    data class Weekly(val weekStart: LocalDate) : StatsPeriod {
        override val startDate: LocalDate = weekStart
        override val endDate: LocalDate = weekStart.plusDays(6)
        override fun previous(): StatsPeriod = Weekly(weekStart.minusWeeks(1))
        override fun next(): StatsPeriod = Weekly(weekStart.plusWeeks(1))

        companion object {
            fun containing(date: LocalDate): Weekly =
                Weekly(date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))
        }
    }

    data class Monthly(val yearMonth: YearMonth) : StatsPeriod {
        override val startDate: LocalDate = yearMonth.atDay(1)
        override val endDate: LocalDate = yearMonth.atEndOfMonth()
        override fun previous(): StatsPeriod = Monthly(yearMonth.minusMonths(1))
        override fun next(): StatsPeriod = Monthly(yearMonth.plusMonths(1))
    }

    data class Yearly(val year: Int) : StatsPeriod {
        override val startDate: LocalDate = LocalDate.of(year, 1, 1)
        override val endDate: LocalDate = LocalDate.of(year, 12, 31)
        override fun previous(): StatsPeriod = Yearly(year - 1)
        override fun next(): StatsPeriod = Yearly(year + 1)
    }
}

data class PeriodChartEntry(
    val label: String,
    val pages: Int,
    val completedCount: Int = 0
)

data class StatsSummary(
    val totalPages: Int,
    val completedCount: Int,
    val elapsedDays: Int,
    val activeDays: Int,
    val avgPagesPerElapsedDay: Double,
    val avgPagesPerActiveDay: Double,
    val streakDays: Int
)

data class CategoryShare(
    val category: String,
    val value: Int,
    val ratio: Float
)

data class StatsSnapshot(
    val period: StatsPeriod,
    val summary: StatsSummary,
    val entries: List<PeriodChartEntry>,
    val categoryShares: List<CategoryShare>
)
