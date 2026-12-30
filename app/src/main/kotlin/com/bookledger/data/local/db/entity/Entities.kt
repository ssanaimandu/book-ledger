package com.bookledger.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bookledger.domain.model.Book
import com.bookledger.domain.model.BookLink
import com.bookledger.domain.model.BookNote
import com.bookledger.domain.model.BookRatingHelper
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.ReadingLog
import com.bookledger.domain.model.ReadingSession
import com.bookledger.domain.model.SessionStatus

@Entity(
    tableName = "books",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["isbn13"], unique = true),
        Index(value = ["category_l1"])
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val isbn13: String?,
    val title: String,
    val subtitle: String? = null,
    val author: String,
    val publisher: String? = null,
    @ColumnInfo(name = "pub_year") val pubYear: Int? = null,
    @ColumnInfo(name = "raw_category") val rawCategory: String? = null,
    @ColumnInfo(name = "category_l1", defaultValue = "'미분류'") val categoryL1: String = "미분류",
    @ColumnInfo(name = "category_l2") val categoryL2: String? = null,
    @ColumnInfo(name = "total_pages", defaultValue = "0") val totalPages: Int = 0,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "cover_local_path") val coverLocalPath: String? = null,
    @ColumnInfo(name = "tags", defaultValue = "''") val tags: String = "",
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    @ColumnInfo(name = "ownership_type", defaultValue = "'OWNED_PAPER'") val ownershipType: String = OwnershipType.OWNED_PAPER.name,
    @ColumnInfo(name = "lent_to") val lentTo: String? = null,
    @ColumnInfo(name = "shelf_name") val shelfName: String? = null,
    @ColumnInfo(name = "rating", defaultValue = "0.0") val rating: Float = 0f,
    val source: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "book_links",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["book_id"])
    ]
)
data class BookLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "book_id") val bookId: Long,
    val label: String,
    val url: String,
    @ColumnInfo(name = "is_primary", defaultValue = "0") val isPrimary: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

@Entity(
    tableName = "reading_sessions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["book_id"]),
        Index(value = ["book_id", "session_number"], unique = true),
        Index(value = ["active_book_id"], unique = true),
        Index(value = ["status"]),
        Index(value = ["finished_date"])
    ]
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "active_book_id") val activeBookId: Long?,
    @ColumnInfo(name = "session_number") val sessionNumber: Int,
    val status: String,
    @ColumnInfo(name = "current_page", defaultValue = "0") val currentPage: Int = 0,
    @ColumnInfo(name = "started_date") val startedDate: String? = null,
    @ColumnInfo(name = "finished_date") val finishedDate: String? = null,
    val memo: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "reading_logs",
    foreignKeys = [
        ForeignKey(
            entity = ReadingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["session_id"]),
        Index(value = ["read_date"]),
        Index(value = ["session_id", "read_date", "id"])
    ]
)
data class ReadingLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "read_date") val readDate: String,
    @ColumnInfo(name = "entry_mode") val entryMode: String,
    @ColumnInfo(name = "start_page") val startPage: Int? = null,
    @ColumnInfo(name = "end_page") val endPage: Int? = null,
    @ColumnInfo(name = "delta_pages") val deltaPages: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

@Entity(
    tableName = "book_notes",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["book_id"])
    ]
)
data class BookNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "page_number") val pageNumber: Int? = null,
    @ColumnInfo(name = "quote_text") val quoteText: String,
    @ColumnInfo(name = "memo_text") val memoText: String? = null,
    @ColumnInfo(name = "photo_local_path") val photoLocalPath: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

fun BookEntity.toDomain(): Book = Book(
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
    tags = BookTagHelper.decode(tags),
    dueDate = dueDate?.takeIf { it.isNotBlank() },
    ownershipType = OwnershipType.fromName(ownershipType),
    lentTo = lentTo?.takeIf { it.isNotBlank() },
    shelfName = shelfName?.takeIf { it.isNotBlank() },
    rating = BookRatingHelper.normalize(rating),
    source = runCatching { BookSource.valueOf(source) }.getOrDefault(BookSource.MANUAL),
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun Book.toEntity(): BookEntity = BookEntity(
    id = id,
    uuid = uuid,
    isbn13 = isbn13?.takeIf { it.isNotBlank() },
    title = title,
    subtitle = subtitle,
    author = author,
    publisher = publisher,
    pubYear = pubYear,
    rawCategory = rawCategory,
    categoryL1 = categoryL1.ifBlank { "미분류" },
    categoryL2 = categoryL2,
    totalPages = totalPages.coerceAtLeast(0),
    coverUrl = coverUrl,
    coverLocalPath = coverLocalPath,
    tags = BookTagHelper.encode(tags),
    dueDate = dueDate?.takeIf { it.isNotBlank() },
    ownershipType = ownershipType.name,
    lentTo = lentTo?.trim()?.takeIf { it.isNotEmpty() },
    shelfName = shelfName?.trim()?.takeIf { it.isNotEmpty() },
    rating = BookRatingHelper.normalize(rating),
    source = source.name,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun BookNoteEntity.toDomain(): BookNote = BookNote(
    id = id,
    uuid = uuid,
    bookId = bookId,
    pageNumber = pageNumber,
    quoteText = quoteText,
    memoText = memoText,
    photoLocalPath = photoLocalPath,
    createdAt = createdAt
)

fun BookLinkEntity.toDomain(): BookLink = BookLink(
    id = id,
    uuid = uuid,
    bookId = bookId,
    label = label,
    url = url,
    isPrimary = isPrimary,
    createdAt = createdAt
)

fun BookLink.toEntity(): BookLinkEntity = BookLinkEntity(
    id = id,
    uuid = uuid,
    bookId = bookId,
    label = label,
    url = url,
    isPrimary = isPrimary,
    createdAt = createdAt
)

fun ReadingSessionEntity.toDomain(): ReadingSession = ReadingSession(
    id = id,
    uuid = uuid,
    bookId = bookId,
    activeBookId = activeBookId,
    sessionNumber = sessionNumber,
    status = SessionStatus.valueOf(status),
    currentPage = currentPage,
    startedDate = startedDate,
    finishedDate = finishedDate,
    memo = memo,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun ReadingSession.toEntity(): ReadingSessionEntity = ReadingSessionEntity(
    id = id,
    uuid = uuid,
    bookId = bookId,
    activeBookId = activeBookId,
    sessionNumber = sessionNumber,
    status = status.name,
    currentPage = currentPage,
    startedDate = startedDate,
    finishedDate = finishedDate,
    memo = memo,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun ReadingLogEntity.toDomain(): ReadingLog = ReadingLog(
    id = id,
    uuid = uuid,
    sessionId = sessionId,
    readDate = readDate,
    entryMode = EntryMode.valueOf(entryMode),
    startPage = startPage,
    endPage = endPage,
    deltaPages = deltaPages,
    createdAt = createdAt
)

fun ReadingLog.toEntity(): ReadingLogEntity = ReadingLogEntity(
    id = id,
    uuid = uuid,
    sessionId = sessionId,
    readDate = readDate,
    entryMode = entryMode.name,
    startPage = startPage,
    endPage = endPage,
    deltaPages = deltaPages,
    createdAt = createdAt
)
