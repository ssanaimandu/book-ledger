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
    val rating: Float = 0f,
    val source: BookSource = BookSource.MANUAL,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /**
     * Returns true when this is a library-borrowed book whose due date has passed,
     * indicating the user no longer physically holds the book.
     */
    fun isLibraryLoanExpired(today: java.time.LocalDate): Boolean {
        if (ownershipType != OwnershipType.LIBRARY) return false
        val due = dueDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return false
        return due.isBefore(today)
    }
}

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
    val PRESET_TAGS = listOf("인생책", "소장", "도서관", "전자책", "개발", "재독", "선물추천", "북클럽")

    fun normalizeTag(raw: String): String =
        raw.trim().removePrefix("#").replace(",", "").trim().take(20)

    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").map(::normalizeTag).filter { it.isNotEmpty() }.distinct()
    }

    fun encode(tags: List<String>): String =
        tags.map(::normalizeTag).filter { it.isNotEmpty() }.distinct().joinToString(",")

    /**
     * Suggests practical filter/organization tags based on existing library books and presets.
     */
    fun recommendTags(books: List<Book>, existingTags: List<String>, maxCount: Int = 6): List<String> {
        val suggested = linkedSetOf<String>()
        // 1. Most frequently used tags from the user's library first
        val freq = books.flatMap { it.tags }.groupingBy { it }.eachCount()
        freq.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
            .forEach { suggested.add(it) }

        // 2. Context-aware suggestions based on book metadata
        if (books.any { !it.dueDate.isNullOrBlank() || it.ownershipType == OwnershipType.LIBRARY }) {
            suggested.add("도서관")
        }
        if (books.any { it.rating >= 4.5f }) {
            suggested.add("인생책")
        }
        if (books.any { it.ownershipType == OwnershipType.EBOOK }) {
            suggested.add("전자책")
        }
        if (books.any { it.categoryL1.contains("기술") || it.categoryL1.contains("컴퓨터") }) {
            suggested.add("개발")
        }
        if (books.any { it.categoryL1.contains("문학") || it.categoryL1.contains("소설") }) {
            suggested.add("소설")
        }
        if (books.any { it.categoryL1.contains("경제") || it.categoryL1.contains("경영") }) {
            suggested.add("경제경영")
        }

        // 3. Fill remaining slots with curated presets
        PRESET_TAGS.forEach { suggested.add(it) }
        existingTags.forEach { suggested.add(it) }
        return suggested.take(maxCount)
    }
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

enum class LibrarySortOption(val displayName: String) {
    RECENT_LOG("최근 기록순"),
    RECENT_REGISTERED("최근 등록순"),
    RATING("별점 높은순"),
    PROGRESS("진행률순"),
    DUE_DATE("반납일 임박순"),
    TITLE("제목순"),
    AUTHOR("저자순"),
    PAGES_DESC("분량 많은순")
}

object BookRatingHelper {
    const val MIN_RATING = 0f
    const val MAX_RATING = 5f
    const val STEP = 0.5f

    /**
     * Clamps [raw] to [0.0, 5.0] and snaps to 0.5 increments.
     */
    fun normalize(raw: Float): Float {
        if (raw.isNaN() || raw.isInfinite()) return 0f
        val clamped = raw.coerceIn(MIN_RATING, MAX_RATING)
        return kotlin.math.round(clamped * 2f) / 2f
    }

    /**
     * Maps horizontal drag/tap fraction [0f..1f] across the 5-star bar to [0.0..5.0] in 0.5 steps.
     * Dragging to the far-left edge (<= 4% of total width) cleanly selects 0.0 stars.
     */
    fun ratingFromFraction(fraction: Float): Float {
        if (fraction.isNaN() || fraction <= 0.04f) return 0f
        val clamped = fraction.coerceIn(0f, 1f)
        val halfSteps = kotlin.math.ceil(clamped * 10f).toInt().coerceIn(0, 10)
        return halfSteps * STEP
    }

    fun format(rating: Float): String {
        val norm = normalize(rating)
        return if (norm % 1f == 0f) {
            "${norm.toInt()}.0"
        } else {
            String.format(java.util.Locale.US, "%.1f", norm)
        }
    }
}

enum class CategoryShareMode {
    BY_PAGES,
    BY_BOOKS
}
