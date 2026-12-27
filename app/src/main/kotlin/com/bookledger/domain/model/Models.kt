package com.bookledger.domain.model

enum class SessionStatus {
    WISH,
    READING,
    DONE,
    DROPPED
}

enum class EntryMode {
    CHECKPOINT,
    DELTA
}

enum class BookSource {
    NATIONAL_LIBRARY,
    MANUAL,
    GOOGLE_BOOKS
}

enum class OwnershipType(val displayName: String) {
    OWNED_PAPER("종이책 소장"),
    EBOOK("전자책"),
    LIBRARY("도서관 대출"),
    LENT_OUT("지인 대여 중"),
    WISHLIST("위시리스트");

    companion object {
        fun fromName(raw: String?): OwnershipType =
            entries.firstOrNull { it.name == raw } ?: OWNED_PAPER
    }
}

enum class LibraryViewMode {
    LIST,
    GRID;

    companion object {
        fun fromName(raw: String?): LibraryViewMode =
            entries.firstOrNull { it.name == raw } ?: LIST
    }
}

data class Book(
    val id: Long = 0L,
    val uuid: String,
    val isbn13: String?,
    val title: String,
    val subtitle: String? = null,
    val author: String,
    val publisher: String? = null,
    val pubYear: Int? = null,
    val rawCategory: String? = null,
    val categoryL1: String = "미분류",
    val categoryL2: String? = null,
    val totalPages: Int = 0,
    val coverUrl: String? = null,
    val coverLocalPath: String? = null,
    val tags: List<String> = emptyList(),
    val dueDate: String? = null,
    val ownershipType: OwnershipType = OwnershipType.OWNED_PAPER,
    val lentTo: String? = null,
    val shelfName: String? = null,
    val source: BookSource = BookSource.MANUAL,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class BookNote(
    val id: Long = 0L,
    val uuid: String,
    val bookId: Long,
    val pageNumber: Int? = null,
    val quoteText: String,
    val memoText: String? = null,
    val photoLocalPath: String? = null,
    val createdAt: Long = 0L
) {
    val photoPaths: List<String>
        get() = BookNotePhotoHelper.decode(photoLocalPath)
}

object BookNotePhotoHelper {
    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun encode(paths: List<String>): String? {
        val cleaned = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (cleaned.isEmpty()) null else cleaned.joinToString("\n")
    }
}

data class DueDateAlarmSettings(
    val enabled: Boolean = true,
    val daysBefore: Int = 1,
    val hour: Int = 12
)

object BookTagHelper {
    val PRESET_TAGS = listOf("소장", "도서관", "인생책", "전자책", "개발")

    fun normalizeTag(raw: String): String =
        raw.trim().removePrefix("#").replace(",", "").trim().take(20)

    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").map(::normalizeTag).filter { it.isNotEmpty() }.distinct()
    }

    fun encode(tags: List<String>): String =
        tags.map(::normalizeTag).filter { it.isNotEmpty() }.distinct().joinToString(",")
}

data class BookLink(
    val id: Long = 0L,
    val uuid: String,
    val bookId: Long,
    val label: String,
    val url: String,
    val isPrimary: Boolean = false,
    val createdAt: Long = 0L
)

data class ReadingSession(
    val id: Long = 0L,
    val uuid: String,
    val bookId: Long,
    val activeBookId: Long?,
    val sessionNumber: Int,
    val status: SessionStatus,
    val currentPage: Int = 0,
    val startedDate: String? = null,
    val finishedDate: String? = null,
    val memo: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class ReadingLog(
    val id: Long = 0L,
    val uuid: String,
    val sessionId: Long,
    val readDate: String,
    val entryMode: EntryMode,
    val startPage: Int? = null,
    val endPage: Int? = null,
    val deltaPages: Int,
    val createdAt: Long = 0L
)

data class BookMetadata(
    val isbn13: String?,
    val title: String,
    val subtitle: String? = null,
    val author: String,
    val publisher: String? = null,
    val pubYear: Int? = null,
    val rawCategory: String? = null,
    val categoryL1: String = "미분류",
    val categoryL2: String? = null,
    val totalPages: Int = 0,
    val coverUrl: String? = null,
    val primaryLinkUrl: String? = null,
    val primaryLinkLabel: String? = null,
    val source: BookSource = BookSource.NATIONAL_LIBRARY
)

data class LibraryBookItem(
    val book: Book,
    val latestSession: ReadingSession,
    val lastReadDate: String?,
    val totalDeltaPages: Int,
    val sessionCount: Int
)

enum class LibrarySortOption {
    RECENT_LOG,
    RECENT_REGISTERED,
    TITLE,
    PROGRESS
}

enum class CategoryShareMode {
    BY_PAGES,
    BY_BOOKS
}
