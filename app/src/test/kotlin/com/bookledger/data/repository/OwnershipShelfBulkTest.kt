package com.bookledger.data.repository

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnershipShelfBulkTest {

    private lateinit var context: Context
    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database)
        backupManager = BackupManager(database = database, appVersion = "1.5.0")
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun ownershipShelfAndLentToPersistAndRoundTripInBackup() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = null,
            title = "객체지향의 사실과 오해",
            subtitle = null,
            author = "조영호",
            publisher = "위키북스",
            pubYear = 2015,
            rawCategory = null,
            categoryL1 = "기술과학",
            categoryL2 = null,
            totalPages = 264,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING,
            links = emptyList(),
            ownershipType = OwnershipType.LENT_OUT,
            lentTo = "철수",
            shelfName = "인생책"
        )

        // Duplicate detection without ISBN (case/whitespace insensitive)
        val dup = repository.findDuplicateByTitleAndAuthor("  객체지향의 사실과 오해 ", "조영호 ")
        assertNotNull(dup)
        assertEquals(bookId, dup!!.book.id)
        assertEquals(OwnershipType.LENT_OUT, dup.book.ownershipType)
        assertEquals("철수", dup.book.lentTo)
        assertEquals("인생책", dup.book.shelfName)

        // Backup & restore round trip
        val exported = backupManager.exportToJson()
        database.bookDao().deleteById(bookId)
        assertNull(repository.findBook(bookId))

        val restored = backupManager.restoreFromJson(exported)
        assertTrue(restored.isSuccess)
        val restoredBook = repository.findBook(bookId)!!
        assertEquals(OwnershipType.LENT_OUT, restoredBook.ownershipType)
        assertEquals("철수", restoredBook.lentTo)
        assertEquals("인생책", restoredBook.shelfName)
    }

    @Test
    fun bulkOrganizationUpdatesTagsShelfOwnershipStatusAndDelete() = runTest {
        val id1 = repository.createBookWithInitialSession(
            isbn13 = null, title = "책 A", subtitle = null, author = "저자 A",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "문학",
            categoryL2 = null, totalPages = 200, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.WISH, links = emptyList()
        )
        val id2 = repository.createBookWithInitialSession(
            isbn13 = null, title = "책 B", subtitle = null, author = "저자 B",
            publisher = null, pubYear = null, rawCategory = null, categoryL1 = "문학",
            categoryL2 = null, totalPages = 300, coverUrl = null, source = BookSource.MANUAL,
            initialStatus = SessionStatus.WISH, links = emptyList()
        )
        val ids = setOf(id1, id2)

        assertEquals(2, repository.bulkAddTag(ids, "#2026추천"))
        assertEquals(2, repository.bulkSetShelfName(ids, "올해 필독서"))
        assertEquals(2, repository.bulkSetOwnershipType(ids, OwnershipType.EBOOK))
        assertEquals(2, repository.bulkChangeStatus(ids, SessionStatus.READING, "2026-12-27"))

        val b1 = repository.findBook(id1)!!
        val b2 = repository.findBook(id2)!!
        assertTrue("2026추천" in b1.tags && "2026추천" in b2.tags)
        assertEquals("올해 필독서", b1.shelfName)
        assertEquals(OwnershipType.EBOOK, b2.ownershipType)

        assertEquals(2, repository.bulkDeleteBooks(ids))
        assertNull(repository.findBook(id1))
        assertNull(repository.findBook(id2))
    }

    @Test
    fun migration3To4AddsOwnershipLentToAndShelfColumnsWithDefaults() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE books (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                uuid TEXT NOT NULL,
                                title TEXT NOT NULL,
                                author TEXT NOT NULL,
                                source TEXT NOT NULL,
                                created_at INTEGER NOT NULL,
                                updated_at INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO books (uuid, title, author, source, created_at, updated_at) VALUES ('u1', '기존 책', '저자', 'MANUAL', 1000, 1000)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        BookLedgerDatabase.MIGRATION_3_4.migrate(db)

        db.query("SELECT ownership_type, lent_to, shelf_name FROM books WHERE uuid = 'u1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("OWNED_PAPER", cursor.getString(0))
            assertTrue(cursor.isNull(1))
            assertTrue(cursor.isNull(2))
        }
        helper.close()
    }
}
