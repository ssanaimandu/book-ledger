package com.bookledger.domain.logic

import com.bookledger.domain.model.CategoryShare
import com.bookledger.domain.model.PeriodChartEntry
import com.bookledger.domain.model.StatsPeriod
import com.bookledger.domain.model.StatsSummary
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

object StatsCalculator {

    private val isoDate = DateTimeFormatter.ISO_LOCAL_DATE
    private val yearMonthFmt = DateTimeFormatter.ofPattern("yyyy-MM")

    fun buildDailyEntries(
        period: StatsPeriod,
        pagesByDate: Map<String, Int>
    ): List<PeriodChartEntry> {
        val dayLabels = listOf("월", "화", "수", "목", "금", "토", "일")
        val entries = mutableListOf<PeriodChartEntry>()
        var cursor = period.startDate
        var idx = 0
        while (!cursor.isAfter(period.endDate)) {
            val key = cursor.format(isoDate)
            val label = if (period is StatsPeriod.Weekly) {
                dayLabels[idx % 7]
            } else {
                cursor.dayOfMonth.toString()
            }
            entries += PeriodChartEntry(
                label = label,
                pages = pagesByDate[key] ?: 0
            )
            cursor = cursor.plusDays(1)
            idx++
        }
        return entries
    }

    fun buildYearlyEntries(
        period: StatsPeriod.Yearly,
        pagesByYearMonth: Map<String, Int>,
        completedByYearMonth: Map<String, Int>
    ): List<PeriodChartEntry> = (1..12).map { month ->
        val key = YearMonth.of(period.year, month).format(yearMonthFmt)
        PeriodChartEntry(
            label = "${month}월",
            pages = pagesByYearMonth[key] ?: 0,
            completedCount = completedByYearMonth[key] ?: 0
        )
    }

    fun computeSummary(
        period: StatsPeriod,
        logicalToday: LocalDate,
        pagesByDate: Map<String, Int>,
        completedCount: Int,
        distinctActiveDatesDesc: List<String>
    ): StatsSummary {
        val totalPages = pagesByDate.values.sum()
        val activeDays = pagesByDate.count { it.value > 0 }
        val elapsedDays = when {
            period.startDate.isAfter(logicalToday) -> 0
            period.endDate.isBefore(logicalToday) ->
                (ChronoUnit.DAYS.between(period.startDate, period.endDate) + 1).toInt()
            else ->
                (ChronoUnit.DAYS.between(period.startDate, logicalToday) + 1).toInt()
        }
        val avgElapsed = if (elapsedDays > 0) totalPages.toDouble() / elapsedDays else 0.0
        val avgActive = if (activeDays > 0) totalPages.toDouble() / activeDays else 0.0
        val streak = computeStreak(logicalToday, distinctActiveDatesDesc)

        return StatsSummary(
            totalPages = totalPages,
            completedCount = completedCount,
            elapsedDays = elapsedDays,
            activeDays = activeDays,
            avgPagesPerElapsedDay = avgElapsed,
            avgPagesPerActiveDay = avgActive,
            streakDays = streak
        )
    }

    fun computeStreak(
        logicalToday: LocalDate,
        distinctActiveDatesDesc: List<String>
    ): Int {
        if (distinctActiveDatesDesc.isEmpty()) return 0
        val dateSet = distinctActiveDatesDesc.toHashSet()
        var cursor = when {
            dateSet.contains(logicalToday.format(isoDate)) -> logicalToday
            dateSet.contains(logicalToday.minusDays(1).format(isoDate)) -> logicalToday.minusDays(1)
            else -> return 0
        }
        var streak = 0
        while (dateSet.contains(cursor.format(isoDate))) {
            streak++
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    fun buildCategoryShares(rawCounts: Map<String, Int>, topN: Int = 5): List<CategoryShare> {
        val positive = rawCounts.filterValues { it > 0 }
            .entries
            .sortedByDescending { it.value }
        if (positive.isEmpty()) return emptyList()

        val total = positive.sumOf { it.value }.toFloat()
        val top = positive.take(topN)
        val remainder = positive.drop(topN).sumOf { it.value }

        val result = top.map { (cat, value) ->
            CategoryShare(category = cat, value = value, ratio = value / total)
        }.toMutableList()

        if (remainder > 0) {
            result += CategoryShare(category = "기타", value = remainder, ratio = remainder / total)
        }
        return result
    }
}
