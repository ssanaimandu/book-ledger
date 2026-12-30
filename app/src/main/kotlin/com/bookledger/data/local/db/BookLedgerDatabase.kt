package com.bookledger.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.bookledger.data.local.db.dao.BackupDao
import com.bookledger.data.local.db.dao.BookDao
import com.bookledger.data.local.db.dao.BookLinkDao
import com.bookledger.data.local.db.dao.BookNoteDao
import com.bookledger.data.local.db.dao.ReadingLogDao
import com.bookledger.data.local.db.dao.ReadingSessionDao
import com.bookledger.data.local.db.dao.StatsDao
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.BookNoteEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity

@Database(
    entities = [
        BookEntity::class,
        BookLinkEntity::class,
        ReadingSessionEntity::class,
        ReadingLogEntity::class,
        BookNoteEntity::class
    ],
    version = BookLedgerDatabase.SCHEMA_VERSION,
    exportSchema = true
)
abstract class BookLedgerDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun bookLinkDao(): BookLinkDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun readingLogDao(): ReadingLogDao
    abstract fun bookNoteDao(): BookNoteDao
    abstract fun statsDao(): StatsDao
    abstract fun backupDao(): BackupDao

    companion object {
        const val SCHEMA_VERSION = 5
        const val DATABASE_NAME = "book_ledger.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE books ADD COLUMN due_date TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_notes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `uuid` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `page_number` INTEGER,
                        `quote_text` TEXT NOT NULL,
                        `memo_text` TEXT,
                        `created_at` INTEGER NOT NULL,
                        FOREIGN KEY(`book_id`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_book_notes_uuid` ON `book_notes` (`uuid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_notes_book_id` ON `book_notes` (`book_id`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE book_notes ADD COLUMN photo_local_path TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN ownership_type TEXT NOT NULL DEFAULT 'OWNED_PAPER'")
                db.execSQL("ALTER TABLE books ADD COLUMN lent_to TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN shelf_name TEXT")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN rating REAL NOT NULL DEFAULT 0.0")
            }
        }

        // Note: fallbackToDestructiveMigration() is intentionally forbidden to prevent data loss.
        fun build(context: Context): BookLedgerDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                BookLedgerDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }
}
