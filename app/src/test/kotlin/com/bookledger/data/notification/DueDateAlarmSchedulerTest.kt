package com.bookledger.data.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DueDateAlarmSchedulerTest {

    private val seoul = ZoneId.of("Asia/Seoul")

    @Test
    fun defaultOneDayBeforeNoonComputesExpectedTrigger() {
        val now = ZonedDateTime.of(LocalDate.of(2026, 12, 26), LocalTime.of(10, 0), seoul)
            .toInstant().toEpochMilli()
        val trigger = DueDateAlarmScheduler.computeTriggerMillis(
            dueDateIso = "2026-12-30",
            daysBefore = 1,
            hour = 12,
            nowMillis = now,
            zoneId = seoul
        )
        val expected = ZonedDateTime.of(LocalDate.of(2026, 12, 29), LocalTime.of(12, 0), seoul)
            .toInstant().toEpochMilli()
        assertNotNull(trigger)
        assertEquals(expected, trigger)
    }

    @Test
    fun sameDayAndThreeDaysBeforeWork() {
        val now = ZonedDateTime.of(LocalDate.of(2026, 12, 26), LocalTime.of(8, 0), seoul)
            .toInstant().toEpochMilli()
        val sameDay = DueDateAlarmScheduler.computeTriggerMillis("2026-12-26", 0, 12, now, seoul)
        assertEquals(
            ZonedDateTime.of(LocalDate.of(2026, 12, 26), LocalTime.of(12, 0), seoul).toInstant().toEpochMilli(),
            sameDay
        )
        val threeDays = DueDateAlarmScheduler.computeTriggerMillis("2026-12-30", 3, 9, now, seoul)
        assertEquals(
            ZonedDateTime.of(LocalDate.of(2026, 12, 27), LocalTime.of(9, 0), seoul).toInstant().toEpochMilli(),
            threeDays
        )
    }

    @Test
    fun pastOrInvalidTriggerReturnsNull() {
        val now = ZonedDateTime.of(LocalDate.of(2026, 12, 26), LocalTime.of(15, 0), seoul)
            .toInstant().toEpochMilli()
        assertNull(DueDateAlarmScheduler.computeTriggerMillis("2026-12-26", 1, 12, now, seoul))
        assertNull(DueDateAlarmScheduler.computeTriggerMillis("2026-12-26", 0, 12, now, seoul))
        assertNull(DueDateAlarmScheduler.computeTriggerMillis("not-a-date", 1, 12, now, seoul))
    }
}
