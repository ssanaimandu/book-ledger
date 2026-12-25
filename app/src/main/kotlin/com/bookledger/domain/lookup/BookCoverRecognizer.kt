package com.bookledger.domain.lookup

data class ExtractedBookQuery(
    val title: String,
    val author: String? = null,
    val publisher: String? = null
)

interface BookCoverRecognizer {
    suspend fun isConfigured(): Boolean = true
    suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery>
}
