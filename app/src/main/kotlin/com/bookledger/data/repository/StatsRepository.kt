package com.bookledger.data.repository

import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.domain.logic.StatsCalculator
import com.bookledger.domain.model.CategoryShareMode
import com.bookledger.domain.model.StatsPeriod
import com.bookledger.domain.model.StatsSnapshot
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class StatsRepository(
    private val database: BookLedgerDatabase
) {
    private val isoDate = DateTimeFormatter.ISO_LOCAL_DATE

    suspend fun loadStats(
        period: StatsPeriod,
        logicalToday: LocalDate,
        categoryMode: CategoryShareMode
    ): StatsSnapshot {
        val statsDao = database.statsDao()
        val startStr = period.startDate.format(isoDate)
        val endStr = period.endDate.format(isoDate)
        val todayStr = logicalToday.format(isoDate)

        val pagesByDate = statsDao.sumPagesByDate(startStr, endStr)
            .associate { it.read_date to it.pages }
        val completedCount = statsDao.countCompleted(startStr, endStr)
        val distinctActiveDates = statsDao.findDistinctActiveDatesDesc(todayStr)

        val summary = StatsCalculator.computeSummary(
            period = period,
            logicalToday = logicalToday,
            pagesByDate = pagesByDate,
            completedCount = completedCount,
            distinctActiveDatesDesc = distinctActiveDates
        )

        val entries = when (period) {
            is StatsPeriod.Weekly, is StatsPeriod.Monthly ->
                StatsCalculator.buildDailyEntries(period, pagesByDate)
            is StatsPeriod.Yearly -> {
                val pagesByYm = statsDao.sumPagesByYearMonth(startStr, endStr)
                    .associate { it.year_month to it.pages }
                val completedByYm = statsDao.countCompletedByYearMonth(startStr, endStr)
                    .associate { it.year_month to it.count }
                StatsCalculator.buildYearlyEntries(period, pagesByYm, completedByYm)
            }
        }

        val rawCategoryCounts = when (categoryMode) {
            CategoryShareMode.BY_PAGES ->
                statsDao.sumPagesByCategory(startStr, endStr).associate { it.category to it.value }
            CategoryShareMode.BY_BOOKS ->
                statsDao.countCompletedBooksByCategory(startStr, endStr).associate { it.category to it.value }
        }
        val categoryShares = StatsCalculator.buildCategoryShares(rawCategoryCounts, topN = 5)

        return StatsSnapshot(
            period = period,
            summary = summary,
            entries = entries,
            categoryShares = categoryShares
        )
    }
}
