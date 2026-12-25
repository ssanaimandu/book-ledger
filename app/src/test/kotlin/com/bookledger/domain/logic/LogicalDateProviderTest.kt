package com.bookledger.domain.logic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LogicalDateProviderTest {

    private val kst = ZoneId.of("Asia/Seoul")

    private fun providerAt(isoInstant: String): LogicalDateProvider =
        LogicalDateProvider(Clock.fixed(Instant.parse(isoInstant), kst))

    @Test
    fun `with cutoff 0 returns calendar date`() {
        // 2026-12-20 00:01 KST == 2026-12-19T15:01:00Z
        val provider = providerAt("2026-12-19T15:01:00Z")
        assertEquals(LocalDate.of(2026, 12, 20), provider.currentLogicalDate(0))
    }

    @Test
    fun `with cutoff 3 returns previous day before 03_00 and current day at 03_00`() {
        // 2026-12-20 02:59 KST == 2026-12-19T17:59:00Z
        assertEquals(
            LocalDate.of(2026, 12, 19),
            providerAt("2026-12-19T17:59:00Z").currentLogicalDate(3)
        )
        // 2026-12-20 03:00 KST == 2026-12-19T18:00:00Z
        assertEquals(
            LocalDate.of(2026, 12, 20),
            providerAt("2026-12-19T18:00:00Z").currentLogicalDate(3)
        )
    }

    @Test
    fun `rejects cutoff hour outside 0 to 4`() {
        val provider = providerAt("2026-12-20T00:00:00Z")
        assertThrows(IllegalArgumentException::class.java) { provider.currentLogicalDate(-1) }
        assertThrows(IllegalArgumentException::class.java) { provider.currentLogicalDate(5) }
    }
}
