package com.bookledger.data.repository

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.ReadingSessionEntity
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookRepositoryTest {

    private lateinit var database: BookLedgerDatabase
    private lateinit var repository: BookRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BookLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepository(database = database, coverImageManager = null)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun enforcesSingleActiveSessionPerBookAndAllowsReReadAfterDone() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = "9788966260959",
            title = "코틀린 인 액션",
            subtitle = null,
            author = "드미트리",
            publisher = "에이콘",
            pubYear = 2024,
            rawCategory = "국내도서>컴퓨터/모바일>Kotlin",
            categoryL1 = "컴퓨터/모바일",
            categoryL2 = "Kotlin",
            totalPages = 500,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.READING,
            links = listOf(BookLink(uuid = "l-1", bookId = 0L, label = "알라딘", url = "https://www.aladin.co.kr", isPrimary = true))
        )

        var threwConstraint = false
        try {
            database.readingSessionDao().insert(
                ReadingSessionEntity(
                    uuid = "dup-active",
                    bookId = bookId,
                    activeBookId = bookId,
                    sessionNumber = 2,
                    status = SessionStatus.WISH.name,
                    createdAt = 1L,
                    updatedAt = 1L
                )
            )
        } catch (_: SQLiteConstraintException) {
            threwConstraint = true
        }
        assertTrue(threwConstraint)

        val firstSession = database.readingSessionDao().findByBookId(bookId).first()
        val markDoneResult = repository.changeSessionStatus(
            sessionId = firstSession.id,
            targetStatus = SessionStatus.DONE,
            date = "2026-12-10",
            recordRemainingPages = true
        )
        assertTrue(markDoneResult.isSuccess)
        assertEquals(500, database.readingSessionDao().findById(firstSession.id)?.currentPage)
        assertNull(database.readingSessionDao().findById(firstSession.id)?.activeBookId)

        // Start 2nd re-read session
        val secondSessionId = repository.startNewSession(bookId).getOrThrow()
        val secondSession = database.readingSessionDao().findById(secondSessionId)!!
        assertEquals(2, secondSession.sessionNumber)
        assertEquals(SessionStatus.READING.name, secondSession.status)
        assertEquals(bookId, secondSession.activeBookId)

        // Reverting 1st DONE session back to READING must fail because 2nd active session exists
        val revertResult = repository.changeSessionStatus(
            sessionId = firstSession.id,
            targetStatus = SessionStatus.READING,
            date = "2026-12-11"
        )
        assertTrue(revertResult.isFailure)
    }

    @Test
    fun deletingBookCascadesToLinksSessionsAndLogs() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = null,
            title = "수동 등록 도서",
            subtitle = null,
            author = "작가",
            publisher = null,
            pubYear = null,
            rawCategory = null,
            categoryL1 = "에세이",
            categoryL2 = null,
            totalPages = 200,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.WISH,
            links = listOf(BookLink(uuid = "l-2", bookId = 0L, label = "교보", url = "https://www.kyobobook.co.kr", isPrimary = true))
        )
        val sessionId = database.readingSessionDao().findByBookId(bookId).first().id
        repository.addLog(sessionId, EntryMode.CHECKPOINT, value = 50, readDate = "2026-12-05")

        repository.deleteBook(bookId)

        assertTrue(database.backupDao().getAllBooks().isEmpty())
        assertTrue(database.backupDao().getAllBookLinks().isEmpty())
        assertTrue(database.backupDao().getAllSessions().isEmpty())
        assertTrue(database.backupDao().getAllLogs().isEmpty())
    }

    @Test
    fun checkpointAddEditDeleteRecalculatesAndRollsBackOnInversion() = runTest {
        val bookId = repository.createBookWithInitialSession(
            isbn13 = null,
            title = "정합성 테스트",
            subtitle = null,
            author = "저자",
            publisher = null,
            pubYear = null,
            rawCategory = null,
            categoryL1 = "소설",
            categoryL2 = null,
            totalPages = 300,
            coverUrl = null,
            source = BookSource.MANUAL,
            initialStatus = SessionStatus.WISH,
            links = emptyList()
        )
        val sessionId = database.readingSessionDao().findByBookId(bookId).first().id

        // First log transitions WISH -> READING and sets started_date to readDate
        val r1 = repository.addLog(sessionId, EntryMode.CHECKPOINT, value = 100, readDate = "2026-12-10")
        assertTrue(r1 is LogMutationResult.Success)
        var session = database.readingSessionDao().findById(sessionId)!!
        assertEquals(SessionStatus.READING.name, session.status)
        assertEquals("2026-12-10", session.startedDate)
        assertEquals(100, session.currentPage)

        // Earlier date checkpoint updates started_date and recalculates deltas
        val r2 = repository.addLog(sessionId, EntryMode.CHECKPOINT, value = 40, readDate = "2026-12-08")
        assertTrue(r2 is LogMutationResult.Success)
        session = database.readingSessionDao().findById(sessionId)!!
        assertEquals("2026-12-08", session.startedDate)
        assertEquals(100, session.currentPage)
        val logsAsc = database.readingLogDao().findBySessionIdAsc(sessionId)
        assertEquals(listOf(40, 60), logsAsc.map { it.deltaPages })

        // Inversion rolls back cleanly
        val r3 = repository.addLog(sessionId, EntryMode.CHECKPOINT, value = 90, readDate = "2026-12-12")
        assertTrue(r3 is LogMutationResult.InversionConflict)
        assertEquals(2, database.readingLogDao().findBySessionIdAsc(sessionId).size)

        // DELTA log does not modify current_page
        val r4 = repository.addLog(sessionId, EntryMode.DELTA, value = 25, readDate = "2026-12-13")
        assertTrue(r4 is LogMutationResult.Success)
        assertEquals(100, database.readingSessionDao().findById(sessionId)!!.currentPage)
        val items = repository.observeLibraryItems().first()
        assertEquals(125, items.first().totalDeltaPages)

        // Delete middle/first checkpoint recalculates
        val firstLogId = database.readingLogDao().findBySessionIdAsc(sessionId).first().id
        val delResult = repository.deleteLog(firstLogId)
        assertTrue(delResult is LogMutationResult.Success)
        val remainingCheckpoints = database.readingLogDao().findCheckpointsAsc(sessionId)
        assertEquals(1, remainingCheckpoints.size)
        assertEquals(0, remainingCheckpoints.first().startPage)
        assertEquals(100, remainingCheckpoints.first().deltaPages)
    }
}
