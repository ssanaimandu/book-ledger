package com.bookledger.domain.logic

import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

class LogicalDateProvider(
    private val clock: Clock = Clock.systemDefaultZone()
) {
    fun currentLogicalDate(dayCutoffHour: Int): LocalDate {
        require(dayCutoffHour in 0..4) { "dayCutoffHour must be between 0 and 4" }
        val now = LocalDateTime.now(clock)
        return if (now.hour < dayCutoffHour) {
            now.toLocalDate().minusDays(1)
        } else {
            now.toLocalDate()
        }
    }
}
