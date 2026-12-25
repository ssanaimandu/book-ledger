package com.bookledger.data.remote

import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.ExtractedBookQuery
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FallbackBookCoverRecognizerTest {

    @Test
    fun `returns primary result without calling secondary when primary succeeds`() = runTest {
        var secondaryCalled = false
        val chain = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.success(ExtractedBookQuery("토지", "박경리"))
                },
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                        secondaryCalled = true
                        return Result.success(ExtractedBookQuery("다른책"))
                    }
                }
            )
        )
        val result = chain.extractBookQuery(byteArrayOf(1))
        assertTrue(result.isSuccess)
        assertEquals("토지", result.getOrThrow().title)
        assertFalse(secondaryCalled)
    }

    @Test
    fun `falls back to secondary when primary fails`() = runTest {
        val chain = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.failure<ExtractedBookQuery>(IllegalStateException("429"))
                },
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.success(ExtractedBookQuery("클린 코드", "마틴"))
                }
            )
        )
        val result = chain.extractBookQuery(byteArrayOf(1))
        assertTrue(result.isSuccess)
        assertEquals("클린 코드", result.getOrThrow().title)
    }

    @Test
    fun `returns failure when all recognizers fail`() = runTest {
        val chain = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.failure<ExtractedBookQuery>(IllegalStateException("openrouter 429"))
                },
                object : BookCoverRecognizer {
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.failure<ExtractedBookQuery>(IllegalStateException("gemini key missing"))
                }
            )
        )
        val result = chain.extractBookQuery(byteArrayOf(1))
        assertTrue(result.isFailure)
    }

    @Test
    fun `skips unconfigured recognizers and preserves real error from configured one`() = runTest {
        var unconfiguredCalled = false
        val chainWithUnconfiguredSecondary = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun isConfigured(): Boolean = true
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.failure<ExtractedBookQuery>(IllegalStateException("OpenRouter 429"))
                },
                object : BookCoverRecognizer {
                    override suspend fun isConfigured(): Boolean = false
                    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                        unconfiguredCalled = true
                        return Result.failure(IllegalStateException("GEMINI_API_KEY missing"))
                    }
                }
            )
        )
        val res1 = chainWithUnconfiguredSecondary.extractBookQuery(byteArrayOf(1))
        assertFalse(unconfiguredCalled)
        assertEquals("OpenRouter 429", res1.exceptionOrNull()?.message)

        val chainWithUnconfiguredPrimary = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun isConfigured(): Boolean = false
                    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                        error("should be skipped")
                    }
                },
                object : BookCoverRecognizer {
                    override suspend fun isConfigured(): Boolean = true
                    override suspend fun extractBookQuery(jpegBytes: ByteArray) =
                        Result.success(ExtractedBookQuery("토지", "박경리"))
                }
            )
        )
        val res2 = chainWithUnconfiguredPrimary.extractBookQuery(byteArrayOf(1))
        assertTrue(res2.isSuccess)
        assertEquals("토지", res2.getOrThrow().title)

        val allUnconfigured = FallbackBookCoverRecognizer(
            listOf(
                object : BookCoverRecognizer {
                    override suspend fun isConfigured(): Boolean = false
                    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
                        error("should be skipped")
                    }
                }
            )
        )
        val res3 = allUnconfigured.extractBookQuery(byteArrayOf(1))
        assertTrue(res3.isFailure)
        assertTrue(res3.exceptionOrNull() is NoConfiguredRecognizerException)
    }
}
