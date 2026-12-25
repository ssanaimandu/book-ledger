package com.bookledger.data.backup

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackupValidatorTest {

    private fun validEnvelope(): BackupEnvelope = BackupEnvelope(
        formatVersion = 1,
        dbSchemaVersion = 1,
        exportedAt = "2026-12-20T12:00:00Z",
        appVersion = "1.0.0",
        counts = BackupCounts(books = 1, bookLinks = 1, readingSessions = 2, readingLogs = 1),
        data = BackupData(
            books = listOf(
                BackupBook(
                    id = 1L,
                    uuid = "book-1",
                    isbn13 = "9788966260959",
                    title = "테스트 도서",
                    author = "저자",
                    source = "NATIONAL_LIBRARY",
                    coverLocalPath = "covers/book-1.webp",
                    createdAt = 1L,
                    updatedAt = 1L
                )
            ),
            bookLinks = listOf(
                BackupBookLink(
                    id = 1L,
                    uuid = "link-1",
                    bookId = 1L,
                    label = "알라딘",
                    url = "https://www.aladin.co.kr",
                    isPrimary = true,
                    createdAt = 1L
                )
            ),
            readingSessions = listOf(
                BackupReadingSession(
                    id = 1L,
                    uuid = "session-1",
                    bookId = 1L,
                    activeBookId = null,
                    sessionNumber = 1,
                    status = "DONE",
                    currentPage = 100,
                    startedDate = "2026-12-01",
                    finishedDate = "2026-12-10",
                    createdAt = 1L,
                    updatedAt = 1L
                ),
                BackupReadingSession(
                    id = 2L,
                    uuid = "session-2",
                    bookId = 1L,
                    activeBookId = 1L,
                    sessionNumber = 2,
                    status = "READING",
                    currentPage = 0,
                    createdAt = 2L,
                    updatedAt = 2L
                )
            ),
            readingLogs = listOf(
                BackupReadingLog(
                    id = 1L,
                    uuid = "log-1",
                    sessionId = 1L,
                    readDate = "2026-12-01",
                    entryMode = "CHECKPOINT",
                    startPage = 0,
                    endPage = 100,
                    deltaPages = 100,
                    createdAt = 1L
                )
            )
        )
    )

    @Test
    fun `valid envelope passes and normalizes active_book_id and nulls cover_local_path`() {
        val result = BackupValidator.validate(validEnvelope())
        assertTrue(result.isSuccess)
        val normalized = result.getOrThrow()
        assertNull(normalized.data.books.first().coverLocalPath)
        assertNull(normalized.data.readingSessions[0].activeBookId)
        assertEquals(1L, normalized.data.readingSessions[1].activeBookId)
    }

    @Test
    fun `rejects unsupported future format_version`() {
        val result = BackupValidator.validate(validEnvelope().copy(formatVersion = 99))
        assertTrue(result.isFailure)
    }

    @Test
    fun `rejects duplicate uuid`() {
        val env = validEnvelope()
        val bad = env.copy(
            data = env.data.copy(
                books = env.data.books + env.data.books.first().copy(id = 2L, isbn13 = null)
            )
        )
        assertTrue(BackupValidator.validate(bad).isFailure)
    }

    @Test
    fun `rejects broken foreign key reference`() {
        val env = validEnvelope()
        val bad = env.copy(
            data = env.data.copy(
                readingLogs = listOf(env.data.readingLogs.first().copy(sessionId = 999L))
            )
        )
        assertTrue(BackupValidator.validate(bad).isFailure)
    }

    @Test
    fun `rejects two active sessions for the same book`() {
        val env = validEnvelope()
        val bad = env.copy(
            data = env.data.copy(
                readingSessions = listOf(
                    env.data.readingSessions[0].copy(status = "WISH"),
                    env.data.readingSessions[1].copy(status = "READING")
                )
            )
        )
        assertTrue(BackupValidator.validate(bad).isFailure)
    }

    @Test
    fun `rejects log with delta_pages less than 1`() {
        val env = validEnvelope()
        val bad = env.copy(
            data = env.data.copy(
                readingLogs = listOf(env.data.readingLogs.first().copy(deltaPages = 0))
            )
        )
        assertTrue(BackupValidator.validate(bad).isFailure)
    }
}
