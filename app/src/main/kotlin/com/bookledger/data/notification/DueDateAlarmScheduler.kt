package com.bookledger.data.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.bookledger.domain.model.Book
import com.bookledger.domain.model.DueDateAlarmSettings
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DueDateAlarmScheduler(private val context: Context) {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    fun scheduleForBook(book: Book, settings: DueDateAlarmSettings) {
        if (!settings.enabled || book.dueDate.isNullOrBlank()) {
            cancelForBook(book.id)
            return
        }
        val triggerAtMillis = computeTriggerMillis(
            dueDateIso = book.dueDate,
            daysBefore = settings.daysBefore,
            hour = settings.hour
        )
        if (triggerAtMillis == null) {
            cancelForBook(book.id)
            return
        }
        val intent = buildPendingIntent(
            bookId = book.id,
            title = book.title,
            dueDate = book.dueDate
        )
        runCatching {
            alarmManager?.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                intent
            )
        }
    }

    fun cancelForBook(bookId: Long) {
        val intent = Intent(context, DueDateAlarmReceiver::class.java).apply {
            action = DueDateAlarmReceiver.ACTION_DUE_REMINDER
        }
        val pending = PendingIntent.getBroadcast(
            context,
            bookId.toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pending != null) {
            runCatching { alarmManager?.cancel(pending) }
            pending.cancel()
        }
    }

    fun rescheduleAll(books: List<Book>, settings: DueDateAlarmSettings) {
        books.forEach { book ->
            if (settings.enabled && !book.dueDate.isNullOrBlank()) {
                scheduleForBook(book, settings)
            } else {
                cancelForBook(book.id)
            }
        }
    }

    private fun buildPendingIntent(
        bookId: Long,
        title: String,
        dueDate: String
    ): PendingIntent {
        val intent = Intent(context, DueDateAlarmReceiver::class.java).apply {
            action = DueDateAlarmReceiver.ACTION_DUE_REMINDER
            putExtra(DueDateAlarmReceiver.EXTRA_BOOK_ID, bookId)
            putExtra(DueDateAlarmReceiver.EXTRA_BOOK_TITLE, title)
            putExtra(DueDateAlarmReceiver.EXTRA_DUE_DATE, dueDate)
        }
        return PendingIntent.getBroadcast(
            context,
            bookId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        fun computeTriggerMillis(
            dueDateIso: String,
            daysBefore: Int,
            hour: Int,
            nowMillis: Long = System.currentTimeMillis(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Long? {
            val dueDate = runCatching { LocalDate.parse(dueDateIso.trim()) }.getOrNull() ?: return null
            val targetDate = dueDate.minusDays(daysBefore.coerceIn(0, 30).toLong())
            val targetTime = LocalTime.of(hour.coerceIn(0, 23), 0)
            val triggerMillis = ZonedDateTime.of(targetDate, targetTime, zoneId)
                .toInstant()
                .toEpochMilli()
            return triggerMillis.takeIf { it > nowMillis }
        }
    }
}
