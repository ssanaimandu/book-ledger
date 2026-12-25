package com.bookledger.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.bookledger.data.local.db.dao.BackupDao
import com.bookledger.data.local.db.dao.BookDao
import com.bookledger.data.local.db.dao.BookLinkDao
import com.bookledger.data.local.db.dao.ReadingLogDao
import com.bookledger.data.local.db.dao.ReadingSessionDao
import com.bookledger.data.local.db.dao.StatsDao
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity

@Database(
    entities = [
        BookEntity::class,
        BookLinkEntity::class,
        ReadingSessionEntity::class,
        ReadingLogEntity::class
    ],
    version = BookLedgerDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class BookLedgerDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun bookLinkDao(): BookLinkDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun readingLogDao(): ReadingLogDao
    abstract fun statsDao(): StatsDao
    abstract fun backupDao(): BackupDao

    companion object {
        const val SCHEMA_VERSION = 1
        const val DATABASE_NAME = "book_ledger.db"

        // Note: fallbackToDestructiveMigration() is intentionally forbidden to prevent data loss.
        fun build(context: Context): BookLedgerDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                BookLedgerDatabase::class.java,
                DATABASE_NAME
            ).build()
    }
}
