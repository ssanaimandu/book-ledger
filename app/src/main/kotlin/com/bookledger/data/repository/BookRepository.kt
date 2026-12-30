package com.bookledger.data.repository

import androidx.room.withTransaction
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.db.entity.BookEntity
import com.bookledger.data.local.db.entity.BookLinkEntity
import com.bookledger.data.local.db.entity.BookNoteEntity
import com.bookledger.data.local.db.entity.ReadingLogEntity
import com.bookledger.data.local.db.entity.ReadingSessionEntity
import com.bookledger.data.local.db.entity.toDomain
import com.bookledger.data.local.db.entity.toEntity
import com.bookledger.data.local.file.CoverImageManager
import com.bookledger.domain.logic.ReadingLogRecalculator
import com.bookledger.domain.logic.RecalculationResult
import com.bookledger.domain.logic.SessionStateRules
import com.bookledger.domain.logic.UrlValidator
import com.bookledger.domain.model.Book
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookNote
import com.bookledger.domain.model.BookRatingHelper
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.LibraryBookItem
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.ReadingLog
import com.bookledger.domain.model.ReadingSession
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface LogMutationResult {
    data class Success(
        val logId: Long,
        val newCurrentPage: Int,
        val exceedsTotalPages: Boolean,
        val reachedTotalPages: Boolean
    ) : LogMutationResult

    data class InversionConflict(
        val previousEndPage: Int,
        val attemptedEndPage: Int,
        val conflictingDate: String
    ) : LogMutationResult

    data class Error(val message: String) : LogMutationResult
}

data class DuplicateBookInfo(
    val book: Book,
    val latestSession: ReadingSession,
    val primaryLinkUrl: String? = null
)

class BookRepository(
    private val database: BookLedgerDatabase,
    private val coverImageManager: CoverImageManager? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun observeLibraryItems(): Flow<List<LibraryBookItem>> = combine(
        database.bookDao().observeAll(),
        database.readingSessionDao().observeAll(),
        database.readingLogDao().observeAll()
    ) { books, sessions, logs ->
        val sessionsByBook = sessions.groupBy { it.bookId }
        val logsBySession = logs.groupBy { it.sessionId }

        books.mapNotNull { bookEntity ->
            val bookSessions = sessionsByBook[bookEntity.id].orEmpty()
            val latest = bookSessions.maxByOrNull { it.sessionNumber } ?: return@mapNotNull null
            val sessionLogs = logsBySession[latest.id].orEmpty()
            val lastReadDate = sessionLogs.maxOfOrNull { it.readDate }
            val totalDelta = sessionLogs.sumOf { it.deltaPages }

            LibraryBookItem(
                book = bookEntity.toDomain(),
                latestSession = latest.toDomain(),
                lastReadDate = lastReadDate,
                totalDeltaPages = totalDelta,
                sessionCount = bookSessions.size
            )
        }
    }

    fun observeBook(bookId: Long): Flow<Book?> =
        database.bookDao().observeById(bookId).map { it?.toDomain() }

    fun observeBookLinks(bookId: Long): Flow<List<BookLink>> =
        database.bookLinkDao().observeByBookId(bookId).map { list -> list.map { it.toDomain() } }

    fun observeSessions(bookId: Long): Flow<List<ReadingSession>> =
        database.readingSessionDao().observeByBookId(bookId).map { list -> list.map { it.toDomain() } }

    fun observeSession(sessionId: Long): Flow<ReadingSession?> =
        database.readingSessionDao().observeById(sessionId).map { it?.toDomain() }

    fun observeLogs(sessionId: Long): Flow<List<ReadingLog>> =
        database.readingLogDao().observeBySessionId(sessionId).map { list -> list.map { it.toDomain() } }

    fun observeNotes(bookId: Long): Flow<List<BookNote>> =
        database.bookNoteDao().observeByBookId(bookId).map { list -> list.map { it.toDomain() } }

    suspend fun addNote(
        bookId: Long,
        pageNumber: Int?,
        quoteText: String,
        memoText: String?,
        photoLocalPath: String? = null,
        noteUuid: String = UUID.randomUUID().toString()
    ): Long {
        val cleanQuote = quoteText.trim()
        val cleanMemo = memoText?.trim()?.takeIf { it.isNotEmpty() }
        val cleanPhoto = photoLocalPath?.takeIf { it.isNotBlank() }
        require(cleanQuote.isNotEmpty() || cleanPhoto != null || cleanMemo != null) {
            "사진, 문장 또는 메모 중 하나 이상 입력해 주세요."
        }
        return database.bookNoteDao().insert(
            BookNoteEntity(
                uuid = noteUuid,
                bookId = bookId,
                pageNumber = pageNumber?.takeIf { it > 0 },
                quoteText = cleanQuote,
                memoText = cleanMemo,
                photoLocalPath = cleanPhoto,
                createdAt = nowMillis()
            )
        )
    }

    suspend fun deleteNote(noteId: Long) {
        val existing = database.bookNoteDao().findById(noteId)
        database.bookNoteDao().deleteById(noteId)
        com.bookledger.domain.model.BookNotePhotoHelper.decode(existing?.photoLocalPath)
            .forEach { path -> coverImageManager?.deleteCover(path) }
    }

    suspend fun findBooksWithDueDate(): List<Book> =
        database.bookDao().findBooksWithDueDate().map { it.toDomain() }

    suspend fun findAllIsbn13(): List<String> =
        database.bookDao().findAllIsbn13()

    suspend fun findBook(bookId: Long): Book? = database.bookDao().findById(bookId)?.toDomain()

    suspend fun findBookLinks(bookId: Long): List<BookLink> =
        database.bookLinkDao().findByBookId(bookId).map { it.toDomain() }

    suspend fun findDuplicateByIsbn13(isbn13: String): DuplicateBookInfo? {
        val book = database.bookDao().findByIsbn13(isbn13) ?: return null
        return buildDuplicateInfo(book)
    }

    suspend fun findDuplicateByTitleAndAuthor(title: String, author: String): DuplicateBookInfo? {
        if (title.isBlank() || author.isBlank()) return null
        val book = database.bookDao().findByTitleAndAuthor(title, author) ?: return null
        return buildDuplicateInfo(book)
    }

    private suspend fun buildDuplicateInfo(book: BookEntity): DuplicateBookInfo? {
        val latest = database.readingSessionDao().findByBookId(book.id).maxByOrNull { it.sessionNumber }
            ?: return null
        val links = database.bookLinkDao().findByBookId(book.id)
        val primaryUrl = links.firstOrNull { it.isPrimary }?.url ?: links.firstOrNull()?.url
        return DuplicateBookInfo(
            book = book.toDomain(),
            latestSession = latest.toDomain(),
            primaryLinkUrl = primaryUrl
        )
    }

    suspend fun createBookWithInitialSession(
        isbn13: String?,
        title: String,
        subtitle: String?,
        author: String,
        publisher: String?,
        pubYear: Int?,
        rawCategory: String?,
        categoryL1: String,
        categoryL2: String?,
        totalPages: Int,
        coverUrl: String?,
        source: BookSource,
        initialStatus: SessionStatus,
        links: List<BookLink>,
        finishedDate: String? = null,
        customCoverBytes: ByteArray? = null,
        tags: List<String> = emptyList(),
        dueDate: String? = null,
        ownershipType: OwnershipType = OwnershipType.OWNED_PAPER,
        lentTo: String? = null,
        shelfName: String? = null,
        rating: Float = 0f
    ): Long {
        val now = nowMillis()
        val bookUuid = UUID.randomUUID().toString()
        val normalizedIsbn = isbn13?.replace("-", "")?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedCoverUrl = coverUrl?.takeIf { it.isNotBlank() }?.let(UrlValidator::normalizeToHttps)

        val bookId = database.withTransaction {
            val insertedBookId = database.bookDao().insert(
                BookEntity(
                    uuid = bookUuid,
                    isbn13 = normalizedIsbn,
                    title = title.trim(),
                    subtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() },
                    author = author.trim(),
                    publisher = publisher?.trim()?.takeIf { it.isNotEmpty() },
                    pubYear = pubYear,
                    rawCategory = rawCategory,
                    categoryL1 = categoryL1.trim().ifBlank { "미분류" },
                    categoryL2 = categoryL2?.trim()?.takeIf { it.isNotEmpty() },
                    totalPages = totalPages.coerceAtLeast(0),
                    coverUrl = normalizedCoverUrl,
                    coverLocalPath = null,
                    tags = BookTagHelper.encode(tags),
                    dueDate = dueDate?.trim()?.takeIf { it.isNotEmpty() },
                    ownershipType = ownershipType.name,
                    lentTo = if (ownershipType == OwnershipType.LENT_OUT) lentTo?.trim()?.takeIf { it.isNotEmpty() } else null,
                    shelfName = shelfName?.trim()?.takeIf { it.isNotEmpty() },
                    rating = BookRatingHelper.normalize(rating),
                    source = source.name,
                    createdAt = now,
                    updatedAt = now
                )
            )

            val validLinks = links.filter { UrlValidator.isValidWebUrl(it.url) }.map { link ->
                BookLinkEntity(
                    uuid = link.uuid.ifBlank { UUID.randomUUID().toString() },
                    bookId = insertedBookId,
                    label = link.label.trim().ifBlank { "링크" },
                    url = link.url.trim(),
                    isPrimary = link.isPrimary,
                    createdAt = now
                )
            }
            if (validLinks.isNotEmpty()) {
                database.bookLinkDao().insertAll(validLinks)
            }

            val initialSessionStatus = if (initialStatus == SessionStatus.DROPPED) SessionStatus.WISH else initialStatus
            val activeBookId = SessionStateRules.computeActiveBookId(initialSessionStatus, insertedBookId)
            database.readingSessionDao().insert(
                ReadingSessionEntity(
                    uuid = UUID.randomUUID().toString(),
                    bookId = insertedBookId,
                    activeBookId = activeBookId,
                    sessionNumber = 1,
                    status = initialSessionStatus.name,
                    currentPage = if (initialSessionStatus == SessionStatus.DONE && totalPages > 0) totalPages else 0,
                    startedDate = null,
                    finishedDate = if (initialSessionStatus == SessionStatus.DONE) finishedDate else null,
                    createdAt = now,
                    updatedAt = now
                )
            )
            insertedBookId
        }

        if (customCoverBytes != null && coverImageManager != null) {
            val localPath = coverImageManager.saveCoverFromBytes(bookUuid, customCoverBytes)
            if (localPath != null) {
                database.bookDao().updateCoverLocalPath(bookId, localPath, nowMillis())
            }
        } else if (normalizedCoverUrl != null && coverImageManager != null) {
            ioScope.launch {
                val localPath = coverImageManager.cacheCover(bookUuid, normalizedCoverUrl)
                if (localPath != null) {
                    database.bookDao().updateCoverLocalPath(bookId, localPath, nowMillis())
                }
            }
        }
        return bookId
    }

    suspend fun updateBook(
        bookId: Long,
        isbn13: String?,
        title: String,
        subtitle: String?,
        author: String,
        publisher: String?,
        pubYear: Int?,
        categoryL1: String,
        categoryL2: String?,
        totalPages: Int,
        coverUrl: String?,
        links: List<BookLink>,
        customCoverBytes: ByteArray? = null,
        clearCoverLocalPath: Boolean = false,
        tags: List<String>? = null,
        dueDate: String? = null,
        updateDueDate: Boolean = false,
        ownershipType: OwnershipType? = null,
        lentTo: String? = null,
        updateLentTo: Boolean = false,
        shelfName: String? = null,
        updateShelfName: Boolean = false,
        rating: Float? = null
    ) {
        val now = nowMillis()
        val normalizedCoverUrl = coverUrl?.takeIf { it.isNotBlank() }?.let(UrlValidator::normalizeToHttps)
        var changedCoverForUuid: String? = null
        var existingUuidForCustomCover: String? = null

        database.withTransaction {
            val existing = database.bookDao().findById(bookId) ?: return@withTransaction
            existingUuidForCustomCover = existing.uuid
            if (customCoverBytes == null && normalizedCoverUrl != existing.coverUrl) {
                changedCoverForUuid = existing.uuid
            }
            val nextLocalPath = when {
                customCoverBytes != null -> null
                clearCoverLocalPath -> null
                normalizedCoverUrl != existing.coverUrl -> null
                else -> existing.coverLocalPath
            }
            database.bookDao().update(
                existing.copy(
                    isbn13 = isbn13?.replace("-", "")?.trim()?.takeIf { it.isNotEmpty() },
                    title = title.trim(),
                    subtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() },
                    author = author.trim(),
                    publisher = publisher?.trim()?.takeIf { it.isNotEmpty() },
                    pubYear = pubYear,
                    categoryL1 = categoryL1.trim().ifBlank { "미분류" },
                    categoryL2 = categoryL2?.trim()?.takeIf { it.isNotEmpty() },
                    totalPages = totalPages.coerceAtLeast(0),
                    coverUrl = normalizedCoverUrl,
                    coverLocalPath = nextLocalPath,
                    tags = if (tags != null) BookTagHelper.encode(tags) else existing.tags,
                    dueDate = if (updateDueDate) dueDate?.trim()?.takeIf { it.isNotEmpty() } else existing.dueDate,
                    ownershipType = ownershipType?.name ?: existing.ownershipType,
                    lentTo = if (updateLentTo) {
                        val effectiveType = ownershipType ?: OwnershipType.fromName(existing.ownershipType)
                        if (effectiveType == OwnershipType.LENT_OUT) lentTo?.trim()?.takeIf { it.isNotEmpty() } else null
                    } else {
                        existing.lentTo
                    },
                    shelfName = if (updateShelfName) shelfName?.trim()?.takeIf { it.isNotEmpty() } else existing.shelfName,
                    rating = rating?.let(BookRatingHelper::normalize) ?: existing.rating,
                    updatedAt = now
                )
            )
            database.bookLinkDao().deleteByBookId(bookId)
            val validLinks = links.filter { UrlValidator.isValidWebUrl(it.url) }.map { link ->
                BookLinkEntity(
                    uuid = link.uuid.ifBlank { UUID.randomUUID().toString() },
                    bookId = bookId,
                    label = link.label.trim().ifBlank { "링크" },
                    url = link.url.trim(),
                    isPrimary = link.isPrimary,
                    createdAt = if (link.createdAt > 0L) link.createdAt else now
                )
            }
            if (validLinks.isNotEmpty()) {
                database.bookLinkDao().insertAll(validLinks)
            }
        }

        val customUuid = existingUuidForCustomCover
        if (customCoverBytes != null && customUuid != null && coverImageManager != null) {
            val localPath = coverImageManager.saveCoverFromBytes(customUuid, customCoverBytes)
            if (localPath != null) {
                database.bookDao().updateCoverLocalPath(bookId, localPath, nowMillis())
            }
        } else {
            val uuid = changedCoverForUuid
            if (uuid != null && normalizedCoverUrl != null && coverImageManager != null) {
                ioScope.launch {
                    val localPath = coverImageManager.cacheCover(uuid, normalizedCoverUrl)
                    if (localPath != null) {
                        database.bookDao().updateCoverLocalPath(bookId, localPath, nowMillis())
                    }
                }
            }
        }
    }

    suspend fun updateTotalPages(bookId: Long, totalPages: Int) {
        if (totalPages < 0) return
        database.bookDao().updateTotalPages(bookId, totalPages, nowMillis())
    }

    suspend fun updateRating(bookId: Long, rating: Float) {
        database.bookDao().updateRating(
            bookId = bookId,
            rating = BookRatingHelper.normalize(rating),
            updatedAt = nowMillis()
        )
    }

    suspend fun deleteBook(bookId: Long) {
        val localPath = database.withTransaction {
            val existing = database.bookDao().findById(bookId)
            database.bookDao().deleteById(bookId)
            existing?.coverLocalPath
        }
        if (localPath != null) {
            coverImageManager?.deleteCover(localPath)
        }
    }

    suspend fun bulkAddTag(bookIds: Set<Long>, rawTag: String): Int {
        val cleanTag = BookTagHelper.normalizeTag(rawTag)
        if (cleanTag.isEmpty() || bookIds.isEmpty()) return 0
        val now = nowMillis()
        var updatedCount = 0
        database.withTransaction {
            bookIds.forEach { id ->
                val entity = database.bookDao().findById(id) ?: return@forEach
                val currentTags = BookTagHelper.decode(entity.tags)
                if (cleanTag !in currentTags) {
                    database.bookDao().update(
                        entity.copy(
                            tags = BookTagHelper.encode(currentTags + cleanTag),
                            updatedAt = now
                        )
                    )
                    updatedCount++
                }
            }
        }
        return updatedCount
    }

    suspend fun bulkSetShelfName(bookIds: Set<Long>, shelfName: String?): Int {
        if (bookIds.isEmpty()) return 0
        val cleanShelf = shelfName?.trim()?.takeIf { it.isNotEmpty() }
        val now = nowMillis()
        var updatedCount = 0
        database.withTransaction {
            bookIds.forEach { id ->
                val entity = database.bookDao().findById(id) ?: return@forEach
                database.bookDao().update(entity.copy(shelfName = cleanShelf, updatedAt = now))
                updatedCount++
            }
        }
        return updatedCount
    }

    suspend fun bulkSetOwnershipType(bookIds: Set<Long>, ownershipType: OwnershipType): Int {
        if (bookIds.isEmpty()) return 0
        val now = nowMillis()
        var updatedCount = 0
        database.withTransaction {
            bookIds.forEach { id ->
                val entity = database.bookDao().findById(id) ?: return@forEach
                val nextLentTo = if (ownershipType == OwnershipType.LENT_OUT) entity.lentTo else null
                database.bookDao().update(
                    entity.copy(
                        ownershipType = ownershipType.name,
                        lentTo = nextLentTo,
                        updatedAt = now
                    )
                )
                updatedCount++
            }
        }
        return updatedCount
    }

    suspend fun bulkChangeStatus(
        bookIds: Set<Long>,
        targetStatus: SessionStatus,
        date: String
    ): Int {
        if (bookIds.isEmpty()) return 0
        var updatedCount = 0
        bookIds.forEach { id ->
            val latest = database.readingSessionDao().findByBookId(id).maxByOrNull { it.sessionNumber }
                ?: return@forEach
            val res = changeSessionStatus(latest.id, targetStatus, date)
            if (res.isSuccess) updatedCount++
        }
        return updatedCount
    }

    suspend fun bulkDeleteBooks(bookIds: Set<Long>): Int {
        if (bookIds.isEmpty()) return 0
        val coverPaths = mutableListOf<String>()
        var deleted = 0
        database.withTransaction {
            bookIds.forEach { id ->
                val existing = database.bookDao().findById(id) ?: return@forEach
                existing.coverLocalPath?.let(coverPaths::add)
                database.bookDao().deleteById(id)
                deleted++
            }
        }
        coverPaths.forEach { coverImageManager?.deleteCover(it) }
        return deleted
    }

    suspend fun startNewSession(bookId: Long): Result<Long> = runCatching {
        val now = nowMillis()
        database.withTransaction {
            val activeCount = database.readingSessionDao().countOtherActiveSessions(bookId, excludeSessionId = -1L)
            require(activeCount == 0) { "이미 진행 중이거나 읽고 싶은 세션이 있습니다." }
            val nextNumber = database.readingSessionDao().getMaxSessionNumber(bookId) + 1
            database.readingSessionDao().insert(
                ReadingSessionEntity(
                    uuid = UUID.randomUUID().toString(),
                    bookId = bookId,
                    activeBookId = bookId,
                    sessionNumber = nextNumber,
                    status = SessionStatus.READING.name,
                    currentPage = 0,
                    startedDate = null,
                    finishedDate = null,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
    }

    suspend fun changeSessionStatus(
        sessionId: Long,
        targetStatus: SessionStatus,
        date: String,
        recordRemainingPages: Boolean = false
    ): Result<Unit> = runCatching {
        val now = nowMillis()
        database.withTransaction {
            val session = database.readingSessionDao().findById(sessionId)
                ?: throw IllegalArgumentException("세션을 찾을 수 없습니다.")
            val currentStatus = SessionStatus.valueOf(session.status)
            val hasOtherActive = database.readingSessionDao()
                .countOtherActiveSessions(session.bookId, excludeSessionId = session.id) > 0

            require(SessionStateRules.canTransition(currentStatus, targetStatus, hasOtherActive)) {
                "상태를 ${currentStatus.name}에서 ${targetStatus.name}(으)로 변경할 수 없습니다."
            }

            var newCurrentPage = session.currentPage
            var newStartedDate = session.startedDate
            if (targetStatus == SessionStatus.DONE && recordRemainingPages) {
                val book = database.bookDao().findById(session.bookId)
                val totalPages = book?.totalPages ?: 0
                if (totalPages > session.currentPage) {
                    val existing = database.readingLogDao().findCheckpointsAsc(session.id).map { it.toDomain() }
                    val candidate = ReadingLog(
                        id = Long.MAX_VALUE,
                        uuid = UUID.randomUUID().toString(),
                        sessionId = session.id,
                        readDate = date,
                        entryMode = EntryMode.CHECKPOINT,
                        endPage = totalPages,
                        deltaPages = 0,
                        createdAt = now
                    )
                    val calc = ReadingLogRecalculator.recalculateCheckpoints(existing + candidate, totalPages)
                    if (calc is RecalculationResult.Success) {
                        val realInsertedId = database.readingLogDao().insert(
                            ReadingLogEntity(
                                uuid = candidate.uuid,
                                sessionId = session.id,
                                readDate = date,
                                entryMode = EntryMode.CHECKPOINT.name,
                                startPage = session.currentPage,
                                endPage = totalPages,
                                deltaPages = totalPages - session.currentPage,
                                createdAt = now
                            )
                        )
                        val updatedExisting = calc.updatedCheckpoints
                            .filter { it.id != Long.MAX_VALUE }
                            .map { it.toEntity() }
                        if (updatedExisting.isNotEmpty()) {
                            database.readingLogDao().updateAll(updatedExisting)
                        }
                        val insertedUpdated = calc.updatedCheckpoints.first { it.id == Long.MAX_VALUE }
                        database.readingLogDao().update(insertedUpdated.copy(id = realInsertedId).toEntity())
                        newCurrentPage = calc.newCurrentPage
                        newStartedDate = database.readingLogDao().findMinReadDate(session.id)
                    }
                }
            }

            val newFinishedDate = when (targetStatus) {
                SessionStatus.DONE -> date
                else -> null
            }
            database.readingSessionDao().update(
                session.copy(
                    status = targetStatus.name,
                    activeBookId = SessionStateRules.computeActiveBookId(targetStatus, session.bookId),
                    currentPage = newCurrentPage,
                    startedDate = newStartedDate,
                    finishedDate = newFinishedDate,
                    updatedAt = now
                )
            )
        }
    }

    suspend fun addLog(
        sessionId: Long,
        mode: EntryMode,
        value: Int,
        readDate: String
    ): LogMutationResult {
        if (value <= 0) {
            return LogMutationResult.Error("페이지 수는 1 이상이어야 합니다.")
        }
        val now = nowMillis()
        return database.withTransaction {
            val session = database.readingSessionDao().findById(sessionId)
                ?: return@withTransaction LogMutationResult.Error("세션을 찾을 수 없습니다.")
            val book = database.bookDao().findById(session.bookId)
                ?: return@withTransaction LogMutationResult.Error("도서를 찾을 수 없습니다.")

            val nextStatus = if (session.status == SessionStatus.WISH.name) {
                SessionStatus.READING
            } else {
                SessionStatus.valueOf(session.status)
            }

            when (mode) {
                EntryMode.DELTA -> {
                    if (!ReadingLogRecalculator.isValidDeltaPages(value)) {
                        return@withTransaction LogMutationResult.Error("읽은 쪽수는 1 이상이어야 합니다.")
                    }
                    val logId = database.readingLogDao().insert(
                        ReadingLogEntity(
                            uuid = UUID.randomUUID().toString(),
                            sessionId = sessionId,
                            readDate = readDate,
                            entryMode = EntryMode.DELTA.name,
                            startPage = null,
                            endPage = null,
                            deltaPages = value,
                            createdAt = now
                        )
                    )
                    val minDate = database.readingLogDao().findMinReadDate(sessionId)
                    database.readingSessionDao().update(
                        session.copy(
                            status = nextStatus.name,
                            activeBookId = SessionStateRules.computeActiveBookId(nextStatus, session.bookId),
                            startedDate = minDate,
                            updatedAt = now
                        )
                    )
                    LogMutationResult.Success(
                        logId = logId,
                        newCurrentPage = session.currentPage,
                        exceedsTotalPages = false,
                        reachedTotalPages = false
                    )
                }

                EntryMode.CHECKPOINT -> {
                    val existing = database.readingLogDao().findCheckpointsAsc(sessionId).map { it.toDomain() }
                    val candidate = ReadingLog(
                        id = Long.MAX_VALUE,
                        uuid = UUID.randomUUID().toString(),
                        sessionId = sessionId,
                        readDate = readDate,
                        entryMode = EntryMode.CHECKPOINT,
                        startPage = null,
                        endPage = value,
                        deltaPages = 0,
                        createdAt = now
                    )
                    when (val result = ReadingLogRecalculator.recalculateCheckpoints(existing + candidate, book.totalPages)) {
                        is RecalculationResult.InversionConflict -> {
                            LogMutationResult.InversionConflict(
                                previousEndPage = result.previousEndPage,
                                attemptedEndPage = result.attemptedEndPage,
                                conflictingDate = result.conflictingLog.readDate
                            )
                        }

                        is RecalculationResult.Success -> {
                            val insertedCalc = result.updatedCheckpoints.first { it.id == Long.MAX_VALUE }
                            val insertedId = database.readingLogDao().insert(
                                insertedCalc.copy(id = 0L).toEntity()
                            )
                            val updatedExisting = result.updatedCheckpoints
                                .filter { it.id != Long.MAX_VALUE }
                                .map { it.toEntity() }
                            if (updatedExisting.isNotEmpty()) {
                                database.readingLogDao().updateAll(updatedExisting)
                            }
                            val minDate = database.readingLogDao().findMinReadDate(sessionId)
                            database.readingSessionDao().update(
                                session.copy(
                                    status = nextStatus.name,
                                    activeBookId = SessionStateRules.computeActiveBookId(nextStatus, session.bookId),
                                    currentPage = result.newCurrentPage,
                                    startedDate = minDate,
                                    updatedAt = now
                                )
                            )
                            LogMutationResult.Success(
                                logId = insertedId,
                                newCurrentPage = result.newCurrentPage,
                                exceedsTotalPages = result.exceedsTotalPages,
                                reachedTotalPages = book.totalPages > 0 && result.newCurrentPage == book.totalPages
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun updateLog(
        logId: Long,
        newValue: Int,
        newReadDate: String
    ): LogMutationResult {
        if (newValue <= 0) {
            return LogMutationResult.Error("페이지 수는 1 이상이어야 합니다.")
        }
        val now = nowMillis()
        return database.withTransaction {
            val target = database.readingLogDao().findById(logId)
                ?: return@withTransaction LogMutationResult.Error("로그를 찾을 수 없습니다.")
            val session = database.readingSessionDao().findById(target.sessionId)
                ?: return@withTransaction LogMutationResult.Error("세션을 찾을 수 없습니다.")
            val book = database.bookDao().findById(session.bookId)
                ?: return@withTransaction LogMutationResult.Error("도서를 찾을 수 없습니다.")

            if (target.entryMode == EntryMode.DELTA.name) {
                database.readingLogDao().update(
                    target.copy(readDate = newReadDate, deltaPages = newValue)
                )
                val minDate = database.readingLogDao().findMinReadDate(session.id)
                database.readingSessionDao().update(session.copy(startedDate = minDate, updatedAt = now))
                return@withTransaction LogMutationResult.Success(
                    logId = logId,
                    newCurrentPage = session.currentPage,
                    exceedsTotalPages = false,
                    reachedTotalPages = false
                )
            }

            val allCheckpoints = database.readingLogDao().findCheckpointsAsc(session.id)
                .map { if (it.id == logId) it.copy(readDate = newReadDate, endPage = newValue).toDomain() else it.toDomain() }

            when (val result = ReadingLogRecalculator.recalculateCheckpoints(allCheckpoints, book.totalPages)) {
                is RecalculationResult.InversionConflict -> {
                    LogMutationResult.InversionConflict(
                        previousEndPage = result.previousEndPage,
                        attemptedEndPage = result.attemptedEndPage,
                        conflictingDate = result.conflictingLog.readDate
                    )
                }

                is RecalculationResult.Success -> {
                    database.readingLogDao().updateAll(result.updatedCheckpoints.map { it.toEntity() })
                    val minDate = database.readingLogDao().findMinReadDate(session.id)
                    database.readingSessionDao().update(
                        session.copy(
                            currentPage = result.newCurrentPage,
                            startedDate = minDate,
                            updatedAt = now
                        )
                    )
                    LogMutationResult.Success(
                        logId = logId,
                        newCurrentPage = result.newCurrentPage,
                        exceedsTotalPages = result.exceedsTotalPages,
                        reachedTotalPages = book.totalPages > 0 && result.newCurrentPage == book.totalPages
                    )
                }
            }
        }
    }

    suspend fun deleteLog(logId: Long): LogMutationResult {
        val now = nowMillis()
        return database.withTransaction {
            val target = database.readingLogDao().findById(logId)
                ?: return@withTransaction LogMutationResult.Error("로그를 찾을 수 없습니다.")
            val session = database.readingSessionDao().findById(target.sessionId)
                ?: return@withTransaction LogMutationResult.Error("세션을 찾을 수 없습니다.")
            val book = database.bookDao().findById(session.bookId)
                ?: return@withTransaction LogMutationResult.Error("도서를 찾을 수 없습니다.")

            database.readingLogDao().deleteById(logId)
            val remainingCheckpoints = database.readingLogDao().findCheckpointsAsc(session.id).map { it.toDomain() }
            val result = ReadingLogRecalculator.recalculateCheckpoints(remainingCheckpoints, book.totalPages)
            when (result) {
                is RecalculationResult.InversionConflict -> {
                    LogMutationResult.InversionConflict(
                        previousEndPage = result.previousEndPage,
                        attemptedEndPage = result.attemptedEndPage,
                        conflictingDate = result.conflictingLog.readDate
                    )
                }

                is RecalculationResult.Success -> {
                    if (result.updatedCheckpoints.isNotEmpty()) {
                        database.readingLogDao().updateAll(result.updatedCheckpoints.map { it.toEntity() })
                    }
                    val minDate = database.readingLogDao().findMinReadDate(session.id)
                    database.readingSessionDao().update(
                        session.copy(
                            currentPage = result.newCurrentPage,
                            startedDate = minDate,
                            updatedAt = now
                        )
                    )
                    LogMutationResult.Success(
                        logId = logId,
                        newCurrentPage = result.newCurrentPage,
                        exceedsTotalPages = result.exceedsTotalPages,
                        reachedTotalPages = false
                    )
                }
            }
        }
    }

    suspend fun restoreDeletedLog(deletedLog: ReadingLog): LogMutationResult =
        addLog(
            sessionId = deletedLog.sessionId,
            mode = deletedLog.entryMode,
            value = if (deletedLog.entryMode == EntryMode.CHECKPOINT) deletedLog.endPage ?: 0 else deletedLog.deltaPages,
            readDate = deletedLog.readDate
        )
}
