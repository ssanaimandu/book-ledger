package com.bookledger.data.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BackupEnvelope(
    @SerialName("format_version") val formatVersion: Int,
    @SerialName("db_schema_version") val dbSchemaVersion: Int,
    @SerialName("exported_at") val exportedAt: String,
    @SerialName("app_version") val appVersion: String,
    val counts: BackupCounts,
    val data: BackupData
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

@Serializable
data class BackupCounts(
    val books: Int,
    @SerialName("book_links") val bookLinks: Int,
    @SerialName("reading_sessions") val readingSessions: Int,
    @SerialName("reading_logs") val readingLogs: Int
)

@Serializable
data class BackupData(
    val books: List<BackupBook>,
    @SerialName("book_links") val bookLinks: List<BackupBookLink>,
    @SerialName("reading_sessions") val readingSessions: List<BackupReadingSession>,
    @SerialName("reading_logs") val readingLogs: List<BackupReadingLog>,
    @SerialName("book_notes") val bookNotes: List<BackupBookNote> = emptyList()
)

@Serializable
data class BackupBookNote(
    val id: Long,
    val uuid: String,
    @SerialName("book_id") val bookId: Long,
    @SerialName("page_number") val pageNumber: Int? = null,
    @SerialName("quote_text") val quoteText: String,
    @SerialName("memo_text") val memoText: String? = null,
    @SerialName("photo_local_path") val photoLocalPath: String? = null,
    @SerialName("created_at") val createdAt: Long
)

@Serializable
data class BackupBook(
    val id: Long,
    val uuid: String,
    val isbn13: String? = null,
    val title: String,
    val subtitle: String? = null,
    val author: String,
    val publisher: String? = null,
    @SerialName("pub_year") val pubYear: Int? = null,
    @SerialName("raw_category") val rawCategory: String? = null,
    @SerialName("category_l1") val categoryL1: String = "미분류",
    @SerialName("category_l2") val categoryL2: String? = null,
    @SerialName("total_pages") val totalPages: Int = 0,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("cover_local_path") val coverLocalPath: String? = null,
    val tags: String = "",
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("ownership_type") val ownershipType: String = "OWNED_PAPER",
    @SerialName("lent_to") val lentTo: String? = null,
    @SerialName("shelf_name") val shelfName: String? = null,
    val rating: Float = 0f,
    val source: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long
)

@Serializable
data class BackupBookLink(
    val id: Long,
    val uuid: String,
    @SerialName("book_id") val bookId: Long,
    val label: String,
    val url: String,
    @SerialName("is_primary") val isPrimary: Boolean = false,
    @SerialName("created_at") val createdAt: Long
)

@Serializable
data class BackupReadingSession(
    val id: Long,
    val uuid: String,
    @SerialName("book_id") val bookId: Long,
    @SerialName("active_book_id") val activeBookId: Long? = null,
    @SerialName("session_number") val sessionNumber: Int,
    val status: String,
    @SerialName("current_page") val currentPage: Int = 0,
    @SerialName("started_date") val startedDate: String? = null,
    @SerialName("finished_date") val finishedDate: String? = null,
    val memo: String? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long
)

@Serializable
data class BackupReadingLog(
    val id: Long,
    val uuid: String,
    @SerialName("session_id") val sessionId: Long,
    @SerialName("read_date") val readDate: String,
    @SerialName("entry_mode") val entryMode: String,
    @SerialName("start_page") val startPage: Int? = null,
    @SerialName("end_page") val endPage: Int? = null,
    @SerialName("delta_pages") val deltaPages: Int,
    @SerialName("created_at") val createdAt: Long
)
