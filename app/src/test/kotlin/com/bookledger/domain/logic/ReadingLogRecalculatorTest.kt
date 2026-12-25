package com.bookledger.domain.logic

import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.ReadingLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadingLogRecalculatorTest {

    private fun checkpoint(id: Long, date: String, endPage: Int): ReadingLog = ReadingLog(
        id = id,
        uuid = "uuid-$id",
        sessionId = 1L,
        readDate = date,
        entryMode = EntryMode.CHECKPOINT,
        startPage = null,
        endPage = endPage,
        deltaPages = 0,
        createdAt = id
    )

    private fun delta(id: Long, date: String, pages: Int): ReadingLog = ReadingLog(
        id = id,
        uuid = "uuid-$id",
        sessionId = 1L,
        readDate = date,
        entryMode = EntryMode.DELTA,
        startPage = null,
        endPage = null,
        deltaPages = pages,
        createdAt = id
    )

    @Test
    fun `recalculates sequential checkpoints and updates current page`() {
        val result = ReadingLogRecalculator.recalculateCheckpoints(
            checkpoints = listOf(
                checkpoint(1L, "2026-12-01", 50),
                checkpoint(2L, "2026-12-02", 120),
                checkpoint(3L, "2026-12-03", 200)
            ),
            totalPages = 300
        )

        assertTrue(result is RecalculationResult.Success)
        val success = result as RecalculationResult.Success
        assertEquals(200, success.newCurrentPage)
        assertFalse(success.exceedsTotalPages)
        assertEquals(listOf(0 to 50, 50 to 70, 120 to 80), success.updatedCheckpoints.map { it.startPage to it.deltaPages })
    }

    @Test
    fun `inserting earlier date checkpoint recalculates subsequent start and delta`() {
        val result = ReadingLogRecalculator.recalculateCheckpoints(
            checkpoints = listOf(
                checkpoint(1L, "2026-12-03", 120),
                checkpoint(Long.MAX_VALUE, "2026-12-01", 40)
            ),
            totalPages = 300
        )

        val success = result as RecalculationResult.Success
        assertEquals(120, success.newCurrentPage)
        assertEquals(listOf(40, 80), success.updatedCheckpoints.map { it.deltaPages })
        assertEquals(listOf(0, 40), success.updatedCheckpoints.map { it.startPage })
    }

    @Test
    fun `deleting middle checkpoint absorbs gap into next checkpoint`() {
        val remaining = listOf(
            checkpoint(1L, "2026-12-01", 50),
            checkpoint(3L, "2026-12-03", 200)
        )
        val success = ReadingLogRecalculator.recalculateCheckpoints(remaining, totalPages = 300) as RecalculationResult.Success
        assertEquals(200, success.newCurrentPage)
        assertEquals(listOf(50, 150), success.updatedCheckpoints.map { it.deltaPages })
    }

    @Test
    fun `detects inversion for backwards page, zero delta, and same-day lower page`() {
        val backwards = ReadingLogRecalculator.recalculateCheckpoints(
            listOf(checkpoint(1L, "2026-12-01", 150), checkpoint(2L, "2026-12-02", 120)),
            totalPages = 300
        )
        assertTrue(backwards is RecalculationResult.InversionConflict)
        assertEquals(150, (backwards as RecalculationResult.InversionConflict).previousEndPage)
        assertEquals(120, backwards.attemptedEndPage)

        val zeroDelta = ReadingLogRecalculator.recalculateCheckpoints(
            listOf(checkpoint(1L, "2026-12-01", 150), checkpoint(2L, "2026-12-02", 150)),
            totalPages = 300
        )
        assertTrue(zeroDelta is RecalculationResult.InversionConflict)

        val sameDayLower = ReadingLogRecalculator.recalculateCheckpoints(
            listOf(checkpoint(1L, "2026-12-01", 150), checkpoint(Long.MAX_VALUE, "2026-12-01", 100)),
            totalPages = 300
        )
        assertTrue(sameDayLower is RecalculationResult.InversionConflict)
    }

    @Test
    fun `handles totalPages 0 without exceeding and flags actual overflow`() {
        val unknownTotal = ReadingLogRecalculator.recalculateCheckpoints(
            listOf(checkpoint(1L, "2026-12-01", 80)),
            totalPages = 0
        ) as RecalculationResult.Success
        assertFalse(unknownTotal.exceedsTotalPages)

        val overflow = ReadingLogRecalculator.recalculateCheckpoints(
            listOf(checkpoint(1L, "2026-12-01", 320)),
            totalPages = 300
        ) as RecalculationResult.Success
        assertTrue(overflow.exceedsTotalPages)
    }

    @Test
    fun `DELTA logs are ignored by checkpoint recalculation and leave currentPage unchanged`() {
        val result = ReadingLogRecalculator.recalculateCheckpoints(
            checkpoints = listOf(
                checkpoint(1L, "2026-12-01", 100),
                delta(2L, "2026-12-02", 35)
            ).filter { it.entryMode == EntryMode.CHECKPOINT },
            totalPages = 300
        ) as RecalculationResult.Success
        assertEquals(100, result.newCurrentPage)
        assertEquals(1, result.updatedCheckpoints.size)
    }

    @Test
    fun `empty checkpoints reset currentPage to 0`() {
        val result = ReadingLogRecalculator.recalculateCheckpoints(emptyList(), totalPages = 300) as RecalculationResult.Success
        assertEquals(0, result.newCurrentPage)
        assertTrue(result.updatedCheckpoints.isEmpty())
        assertFalse(result.exceedsTotalPages)
    }
}
