package com.bookledger.data.remote.homeserver

import com.bookledger.domain.lookup.ExtractedBookQuery
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GoogleAuthRequestDto(
    val idToken: String
)

@Serializable
data class GoogleAuthResponseDto(
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val apiToken: String = "",
    val nlApiKey: String = ""
)

@Serializable
data class GoogleRegistrationRequestDto(
    val idToken: String,
    val displayName: String = "",
    val note: String = ""
)

@Serializable
data class GoogleRegistrationResponseDto(
    val id: Long = 0L,
    val email: String = "",
    val displayName: String = "",
    val note: String = "",
    val status: String = "",
    val message: String = ""
)

@Serializable
data class HomeServerClientConfigDto(
    val userId: String? = null,
    val nlApiKey: String = ""
)

@Serializable
data class FamilyShelfSyncRequestDto(
    val isbns: List<String> = emptyList()
)

@Serializable
data class FamilyShelfSyncResponseDto(
    val userId: String = "",
    val count: Int = 0
)

@Serializable
data class FamilyOwnerDto(
    val userId: String = "",
    val displayName: String = ""
)

@Serializable
data class FamilyIsbnLookupResponseDto(
    val isbn13: String = "",
    val owners: List<FamilyOwnerDto> = emptyList()
)

@Serializable
data class HomeServerHealthDto(
    val status: String = "",
    val version: String = "",
    val litellm: String = "",
    @SerialName("nl_api_configured")
    val nlApiConfigured: Boolean = false,
    val authenticated: Boolean? = null,
    val userId: String? = null,
    val timestamp: String = ""
)

@Serializable
data class HomeServerBookDto(
    val isbn13: String? = null,
    val title: String = "",
    val author: String = "",
    val publisher: String? = null,
    val pubYear: Int? = null,
    val rawCategory: String? = null,
    val categoryL1: String = "미분류",
    val categoryL2: String? = null,
    val totalPages: Int = 0,
    val coverUrl: String? = null,
    val sources: List<String> = emptyList(),
    val cacheHit: Boolean = false
) {
    fun toBookMetadata(): BookMetadata {
        val primarySource = when {
            sources.contains("nl") -> BookSource.NATIONAL_LIBRARY
            sources.contains("google_books") -> BookSource.GOOGLE_BOOKS
            else -> BookSource.NATIONAL_LIBRARY
        }
        return BookMetadata(
            isbn13 = isbn13?.takeIf { it.isNotBlank() },
            title = title,
            author = author,
            publisher = publisher?.takeIf { it.isNotBlank() },
            pubYear = pubYear,
            rawCategory = rawCategory?.takeIf { it.isNotBlank() },
            categoryL1 = categoryL1.ifBlank { "미분류" },
            categoryL2 = categoryL2?.takeIf { it.isNotBlank() },
            totalPages = totalPages.coerceAtLeast(0),
            coverUrl = coverUrl?.takeIf { it.isNotBlank() },
            source = primarySource
        )
    }
}

@Serializable
data class HomeServerSearchResponseDto(
    val query: String = "",
    val author: String? = null,
    val items: List<HomeServerBookDto> = emptyList()
)

@Serializable
data class HomeServerExtractedQueryDto(
    val title: String = "",
    val author: String? = null,
    val publisher: String? = null
) {
    fun toExtractedBookQuery(): ExtractedBookQuery = ExtractedBookQuery(
        title = title,
        author = author?.takeIf { it.isNotBlank() },
        publisher = publisher?.takeIf { it.isNotBlank() }
    )
}

@Serializable
data class HomeServerRecognizeCoverResponseDto(
    val extractedQuery: HomeServerExtractedQueryDto,
    val modelUsed: String = "",
    val candidates: List<HomeServerBookDto> = emptyList()
)

@Serializable
data class HomeServerBackupSnapshotDto(
    val userId: String = "",
    val filename: String = "",
    val sourceMode: String = "",
    val schemaVersion: Int = 1,
    val appVersion: String = "",
    val bookCount: Int = 0,
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class HomeServerBackupListResponseDto(
    val userId: String = "",
    val snapshots: List<HomeServerBackupSnapshotDto> = emptyList()
)

@Serializable
data class MonthlyReportRequestDto(
    val yearMonth: String,
    val totalPages: Int = 0,
    val completedCount: Int = 0,
    val activeDays: Int = 0,
    val streakDays: Int = 0,
    val topCategories: List<String> = emptyList(),
    val completedBooks: List<String> = emptyList(),
    val readingBooks: List<String> = emptyList(),
    val forceRefresh: Boolean = false
)

@Serializable
data class MonthlyReportRecommendationDto(
    val title: String = "",
    val author: String = "",
    val reason: String = ""
)

@Serializable
data class MonthlyReportResponseDto(
    val yearMonth: String = "",
    val cached: Boolean = false,
    val modelUsed: String = "",
    val generatedAt: Long = 0L,
    val summary: String = "",
    val highlights: List<String> = emptyList(),
    val recommendations: List<MonthlyReportRecommendationDto> = emptyList()
)

data class HomeServerCoverResult(
    val extractedQuery: ExtractedBookQuery,
    val modelUsed: String,
    val candidates: List<BookMetadata>
)
