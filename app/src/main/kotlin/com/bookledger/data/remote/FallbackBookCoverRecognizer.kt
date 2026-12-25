package com.bookledger.data.remote

import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.ExtractedBookQuery

class NoConfiguredRecognizerException :
    IllegalStateException("설정된 AI 표지 인식 API 키가 없습니다.")

class FallbackBookCoverRecognizer(
    private val recognizers: List<BookCoverRecognizer>
) : BookCoverRecognizer {

    override suspend fun isConfigured(): Boolean = recognizers.any { it.isConfigured() }

    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
        val configured = recognizers.filter { it.isConfigured() }
        if (configured.isEmpty()) {
            return Result.failure(NoConfiguredRecognizerException())
        }
        var lastError: Throwable? = null
        for (recognizer in configured) {
            val result = recognizer.extractBookQuery(jpegBytes)
            if (result.isSuccess) return result
            lastError = result.exceptionOrNull()
        }
        return Result.failure(lastError ?: NoConfiguredRecognizerException())
    }
}
