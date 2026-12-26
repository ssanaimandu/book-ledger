package com.bookledger.data.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bookledger.BookLedgerApp
import com.bookledger.MainActivity
import com.bookledger.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DueDateAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DUE_REMINDER -> {
                val bookId = intent.getLongExtra(EXTRA_BOOK_ID, 0L)
                val title = intent.getStringExtra(EXTRA_BOOK_TITLE).orEmpty().ifBlank { "도서관 대출 도서" }
                val dueDate = intent.getStringExtra(EXTRA_DUE_DATE).orEmpty()
                showNotification(context, bookId, title, dueDate)
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                val pendingResult = goAsync()
                val app = context.applicationContext as? BookLedgerApp ?: run {
                    pendingResult.finish()
                    return
                }
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val settings = app.appContainer.userPreferences.getDueDateAlarmSettings()
                        val books = app.appContainer.bookRepository.findBooksWithDueDate()
                        app.appContainer.dueDateAlarmScheduler.rescheduleAll(books, settings)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun showNotification(context: Context, bookId: Long, title: String, dueDate: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            bookId.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (dueDate.isNotBlank()) {
            "『$title』 반납 예정일이 ${dueDate}입니다."
        } else {
            "『$title』 도서관 반납일을 확인해 주세요."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("도서관 반납 알림")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_BASE_ID + bookId.toInt(), notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "도서관 반납일 알림",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "설정한 도서관 반납일 전에 알림을 보냅니다."
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_DUE_REMINDER = "com.bookledger.ACTION_DUE_DATE_REMINDER"
        const val EXTRA_BOOK_ID = "extra_book_id"
        const val EXTRA_BOOK_TITLE = "extra_book_title"
        const val EXTRA_DUE_DATE = "extra_due_date"
        const val CHANNEL_ID = "due_date_reminders"
        private const val NOTIFICATION_BASE_ID = 4000
    }
}
