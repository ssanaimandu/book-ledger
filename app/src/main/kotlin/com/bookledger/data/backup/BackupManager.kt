package com.bookledger.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.BookNoteEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity
import com.bookledger.data.local.file.CoverImageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

class BackupManager(
    private val database: BookLedgerDatabase,
    private val appVersion: String,
    private val coverImageManager: CoverImageManager? = null
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportToJson(): String = withContext(Dispatchers.IO) {
        val backupDao = database.backupDao()
        val books = backupDao.getAllBooks().map { it.toBackup() }
        val links = backupDao.getAllBookLinks().map { it.toBackup() }
        val sessions = backupDao.getAllSessions().map { it.toBackup() }
        val logs = backupDao.getAllLogs().map { it.toBackup() }
        val notes = backupDao.getAllNotes().map { it.toBackup() }

        val envelope = BackupEnvelope(
            formatVersion = BackupEnvelope.CURRENT_FORMAT_VERSION,
            dbSchemaVersion = BookLedgerDatabase.SCHEMA_VERSION,
            exportedAt = Instant.now().toString(),
            appVersion = appVersion,
            counts = BackupCounts(
                books = books.size,
                bookLinks = links.size,
                readingSessions = sessions.size,
                readingLogs = logs.size
            ),
            data = BackupData(
                books = books,
                bookLinks = links,
                readingSessions = sessions,
                readingLogs = logs,
                bookNotes = notes
            )
        )
        json.encodeToString(envelope)
    }

    suspend fun exportToUri(context: Context, uri: Uri): Result<BackupCounts> = runCatching {
        val payload = exportToJson()
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(payload.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: throw IllegalStateException("파일 출력 스트림을 열 수 없습니다.")
        }
        val parsed = json.decodeFromString<BackupEnvelope>(payload)
        parsed.counts
    }

    suspend fun restoreFromJson(
        rawJson: String,
        preserveCoverPaths: Boolean = false
    ): Result<BackupCounts> = runCatching {
        val parsed = json.decodeFromString<BackupEnvelope>(rawJson)
        val validated = BackupValidator.validate(parsed, preserveCoverPaths = preserveCoverPaths).getOrThrow()

        database.withTransaction {
            val backupDao = database.backupDao()
            // Clear child -> parent
            backupDao.clearNotes()
            backupDao.clearLogs()
            backupDao.clearSessions()
            backupDao.clearBookLinks()
            backupDao.clearBooks()

            // Insert parent -> child preserving original IDs
            backupDao.insertBooks(validated.data.books.map { it.toEntity(preserveCoverPaths) })
            backupDao.insertBookLinks(validated.data.bookLinks.map { it.toEntity() })
            backupDao.insertSessions(validated.data.readingSessions.map { it.toEntity() })
            backupDao.insertLogs(validated.data.readingLogs.map { it.toEntity() })
            if (validated.data.bookNotes.isNotEmpty()) {
                backupDao.insertNotes(validated.data.bookNotes.map { it.toEntity(preserveCoverPaths) })
            }
        }

        if (!preserveCoverPaths) {
            coverImageManager?.clearAllCovers()
        }
        BackupCounts(
            books = validated.data.books.size,
            bookLinks = validated.data.bookLinks.size,
            readingSessions = validated.data.readingSessions.size,
            readingLogs = validated.data.readingLogs.size
        )
    }

    suspend fun restoreFromUri(context: Context, uri: Uri): Result<BackupCounts> = runCatching {
        val rawJson = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IllegalStateException("파일 입력 스트림을 열 수 없습니다.")
        }
        restoreFromJson(rawJson).getOrThrow()
    }

    private fun BookEntity.toBackup() = BackupBook(
        id = id,
        uuid = uuid,
        isbn13 = isbn13,
        title = title,
        subtitle = subtitle,
        author = author,
        publisher = publisher,
        pubYear = pubYear,
        rawCategory = rawCategory,
        categoryL1 = categoryL1,
        categoryL2 = categoryL2,
        totalPages = totalPages,
        coverUrl = coverUrl,
        coverLocalPath = coverLocalPath,
        tags = tags,
        dueDate = dueDate,
        source = source,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun BackupBook.toEntity(preserveCoverPaths: Boolean) = BookEntity(
        id = id,
        uuid = uuid,
        isbn13 = isbn13,
        title = title,
        subtitle = subtitle,
        author = author,
        publisher = publisher,
        pubYear = pubYear,
        rawCategory = rawCategory,
        categoryL1 = categoryL1.ifBlank { "미분류" },
        categoryL2 = categoryL2,
        totalPages = totalPages,
        coverUrl = coverUrl,
        coverLocalPath = if (preserveCoverPaths) coverLocalPath else null,
        tags = tags,
        dueDate = dueDate?.takeIf { it.isNotBlank() },
        source = source,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun BookLinkEntity.toBackup() = BackupBookLink(
        id = id,
        uuid = uuid,
        bookId = bookId,
        label = label,
        url = url,
        isPrimary = isPrimary,
        createdAt = createdAt
    )

    private fun BackupBookLink.toEntity() = BookLinkEntity(
        id = id,
        uuid = uuid,
        bookId = bookId,
        label = label,
        url = url,
        isPrimary = isPrimary,
        createdAt = createdAt
    )

    private fun ReadingSessionEntity.toBackup() = BackupReadingSession(
        id = id,
        uuid = uuid,
        bookId = bookId,
        activeBookId = activeBookId,
        sessionNumber = sessionNumber,
        status = status,
        currentPage = currentPage,
        startedDate = startedDate,
        finishedDate = finishedDate,
        memo = memo,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun BackupReadingSession.toEntity() = ReadingSessionEntity(
        id = id,
        uuid = uuid,
        bookId = bookId,
        activeBookId = activeBookId,
        sessionNumber = sessionNumber,
        status = status,
        currentPage = currentPage,
        startedDate = startedDate,
        finishedDate = finishedDate,
        memo = memo,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun ReadingLogEntity.toBackup() = BackupReadingLog(
        id = id,
        uuid = uuid,
        sessionId = sessionId,
        readDate = readDate,
        entryMode = entryMode,
        startPage = startPage,
        endPage = endPage,
        deltaPages = deltaPages,
        createdAt = createdAt
    )

    private fun BackupReadingLog.toEntity() = ReadingLogEntity(
        id = id,
        uuid = uuid,
        sessionId = sessionId,
        readDate = readDate,
        entryMode = entryMode,
        startPage = startPage,
        endPage = endPage,
        deltaPages = deltaPages,
        createdAt = createdAt
    )

    private fun BookNoteEntity.toBackup() = BackupBookNote(
        id = id,
        uuid = uuid,
        bookId = bookId,
        pageNumber = pageNumber,
        quoteText = quoteText,
        memoText = memoText,
        photoLocalPath = photoLocalPath,
        createdAt = createdAt
    )

    private fun BackupBookNote.toEntity(preserveCoverPaths: Boolean) = BookNoteEntity(
        id = id,
        uuid = uuid,
        bookId = bookId,
        pageNumber = pageNumber,
        quoteText = quoteText,
        memoText = memoText,
        photoLocalPath = if (preserveCoverPaths) photoLocalPath else null,
        createdAt = createdAt
    )
}
