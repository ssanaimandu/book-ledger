package com.bookledger.domain.logic

import com.bookledger.domain.model.StatsPeriod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class StatsCalculatorTest {

    @Test
    fun `weekly chart zero-fills all 7 days monday to sunday`() {
        val period = StatsPeriod.Weekly.containing(LocalDate.of(2026, 12, 16)) // Wednesday
        assertEquals(LocalDate.of(2026, 12, 14), period.startDate)
        assertEquals(LocalDate.of(2026, 12, 20), period.endDate)

        val entries = StatsCalculator.buildDailyEntries(
            period = period,
            pagesByDate = mapOf(
                "2026-12-14" to 30,
                "2026-12-17" to 50
            )
        )
        assertEquals(7, entries.size)
        assertEquals(listOf(30, 0, 0, 50, 0, 0, 0), entries.map { it.pages })
    }

    @Test
    fun `monthly chart zero-fills february length accurately`() {
        val period = StatsPeriod.Monthly(YearMonth.of(2026, 2))
        val entries = StatsCalculator.buildDailyEntries(period, mapOf("2026-02-01" to 20))
        assertEquals(28, entries.size)
        assertEquals(20, entries.first().pages)
        assertEquals(0, entries.last().pages)
    }

    @Test
    fun `yearly chart zero-fills 12 months with pages and completed counts`() {
        val period = StatsPeriod.Yearly(2026)
        val entries = StatsCalculator.buildYearlyEntries(
            period = period,
            pagesByYearMonth = mapOf("2026-01" to 100, "2026-12" to 250),
            completedByYearMonth = mapOf("2026-12" to 2)
        )
        assertEquals(12, entries.size)
        assertEquals(100, entries[0].pages)
        assertEquals(0, entries[5].pages)
        assertEquals(250, entries[11].pages)
        assertEquals(2, entries[11].completedCount)
    }

    @Test
    fun `calculates elapsed and active averages with zero-denominator guard`() {
        val logicalToday = LocalDate.of(2026, 12, 10)
        val period = StatsPeriod.Monthly(YearMonth.of(2026, 12))

        val summary = StatsCalculator.computeSummary(
            period = period,
            logicalToday = logicalToday,
            pagesByDate = mapOf("2026-12-01" to 40, "2026-12-05" to 60),
            completedCount = 1,
            distinctActiveDatesDesc = listOf("2026-12-05", "2026-12-01")
        )
        assertEquals(100, summary.totalPages)
        assertEquals(10, summary.elapsedDays)
        assertEquals(2, summary.activeDays)
        assertEquals(10.0, summary.avgPagesPerElapsedDay, 0.001)
        assertEquals(50.0, summary.avgPagesPerActiveDay, 0.001)
        assertEquals(0, summary.streakDays)

        val empty = StatsCalculator.computeSummary(
            period = StatsPeriod.Monthly(YearMonth.of(2027, 1)),
            logicalToday = logicalToday,
            pagesByDate = emptyMap(),
            completedCount = 0,
            distinctActiveDatesDesc = emptyList()
        )
        assertEquals(0, empty.elapsedDays)
        assertEquals(0.0, empty.avgPagesPerElapsedDay, 0.001)
        assertEquals(0.0, empty.avgPagesPerActiveDay, 0.001)
    }

    @Test
    fun `streak starts from today when recorded today, otherwise from yesterday`() {
        val today = LocalDate.of(2026, 12, 20)
        assertEquals(
            3,
            StatsCalculator.computeStreak(today, listOf("2026-12-20", "2026-12-19", "2026-12-18", "2026-12-16"))
        )
        assertEquals(
            2,
            StatsCalculator.computeStreak(today, listOf("2026-12-19", "2026-12-18", "2026-12-16"))
        )
        assertEquals(
            0,
            StatsCalculator.computeStreak(today, listOf("2026-12-18"))
        )
    }

    @Test
    fun `canGoNext blocks moving into future periods`() {
        val today = LocalDate.of(2026, 12, 20)
        assertFalse(StatsPeriod.Monthly(YearMonth.of(2026, 12)).canGoNext(today))
        assertTrue(StatsPeriod.Monthly(YearMonth.of(2026, 11)).canGoNext(today))
        assertFalse(StatsPeriod.Yearly(2026).canGoNext(today))
        assertTrue(StatsPeriod.Yearly(2025).canGoNext(today))
    }

    @Test
    fun `category shares keep top 5 and aggregate remainder into 기타`() {
        val shares = StatsCalculator.buildCategoryShares(
            mapOf(
                "A" to 100,
                "B" to 90,
                "C" to 80,
                "D" to 70,
                "E" to 60,
                "F" to 50,
                "G" to 50
            )
        )
        assertEquals(6, shares.size)
        assertEquals("A", shares[0].category)
        assertEquals("기타", shares[5].category)
        assertEquals(100, shares[5].value)
        assertEquals(0.2f, shares[0].ratio, 0.001f)
        assertEquals(0.2f, shares[5].ratio, 0.001f)
    }
}
