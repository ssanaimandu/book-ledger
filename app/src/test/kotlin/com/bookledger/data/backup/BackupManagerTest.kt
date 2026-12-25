package com.bookledger.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupManagerTest {

    private lateinit var database: BookLedgerDatabase
    private lateinit var backupManager: BackupManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        backupManager = BackupManager(database = database, appVersion = "1.0.0")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedSampleData() {
        val backupDao = database.backupDao()
        backupDao.insertBooks(
            listOf(
                BookEntity(
                    id = 10L,
                    uuid = "book-uuid-10",
                    isbn13 = "9788966260959",
                    title = "샘플 책",
                    author = "홍길동",
                    coverLocalPath = "covers/book-uuid-10.webp",
                    coverUrl = "https://image.aladin.co.kr/sample.jpg",
                    source = "NATIONAL_LIBRARY",
                    createdAt = 100L,
                    updatedAt = 200L
                )
            )
        )
        backupDao.insertBookLinks(
            listOf(
                BookLinkEntity(
                    id = 20L,
                    uuid = "link-uuid-20",
                    bookId = 10L,
                    label = "알라딘",
                    url = "https://www.aladin.co.kr",
                    isPrimary = true,
                    createdAt = 100L
                )
            )
        )
        backupDao.insertSessions(
            listOf(
                ReadingSessionEntity(
                    id = 30L,
                    uuid = "session-uuid-30",
                    bookId = 10L,
                    activeBookId = 10L,
                    sessionNumber = 1,
                    status = "READING",
                    currentPage = 120,
                    startedDate = "2026-12-01",
                    createdAt = 100L,
                    updatedAt = 200L
                )
            )
        )
        backupDao.insertLogs(
            listOf(
                ReadingLogEntity(
                    id = 40L,
                    uuid = "log-uuid-40",
                    sessionId = 30L,
                    readDate = "2026-12-01",
                    entryMode = "CHECKPOINT",
                    startPage = 0,
                    endPage = 120,
                    deltaPages = 120,
                    createdAt = 100L
                )
            )
        )
    }

    @Test
    fun exportAndRestorePreservesIdsAndClearsLocalCoverPath() = runTest {
        seedSampleData()
        val exportedJson = backupManager.exportToJson()
        assertTrue(exportedJson.contains("\"format_version\""))
        assertTrue(exportedJson.contains("\"book-uuid-10\""))

        // Clear DB and add unrelated row to prove replace works
        database.backupDao().clearLogs()
        database.backupDao().clearSessions()
        database.backupDao().clearBookLinks()
        database.backupDao().clearBooks()

        val restoreResult = backupManager.restoreFromJson(exportedJson)
        assertTrue(restoreResult.isSuccess)

        val books = database.backupDao().getAllBooks()
        assertEquals(1, books.size)
        assertEquals(10L, books.first().id)
        assertNull(books.first().coverLocalPath)
        assertEquals("https://image.aladin.co.kr/sample.jpg", books.first().coverUrl)

        assertEquals(20L, database.backupDao().getAllBookLinks().first().id)
        assertEquals(30L, database.backupDao().getAllSessions().first().id)
        assertEquals(40L, database.backupDao().getAllLogs().first().id)
    }

    @Test
    fun corruptedJsonRestoreDoesNotModifyExistingDatabase() = runTest {
        seedSampleData()
        val restoreResult = backupManager.restoreFromJson("{ invalid json ...")
        assertTrue(restoreResult.isFailure)

        assertEquals(1, database.backupDao().getAllBooks().size)
        assertEquals(1, database.backupDao().getAllLogs().size)
        assertEquals("샘플 책", database.backupDao().getAllBooks().first().title)
    }
}
