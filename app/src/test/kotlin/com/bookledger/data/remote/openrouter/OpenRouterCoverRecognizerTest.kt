package com.bookledger.data.remote.openrouter

import com.bookledger.data.remote.HttpClientFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OpenRouterCoverRecognizerTest {

    @Test
    fun `parses plain json and fenced json book query responses`() {
        val plain = """{"title":"클린 코드","author":"로버트 C. 마틴","publisher":"인사이트"}"""
        val q1 = OpenRouterResponseParser.parseExtractedQuery(plain)
        assertEquals("클린 코드", q1.title)
        assertEquals("로버트 C. 마틴", q1.author)
        assertEquals("인사이트", q1.publisher)

        val fenced = """
            여기에 추출 결과입니다:
            ```json
            {"title": "토지", "author": "박경리", "publisher": null}
            ```
        """.trimIndent()
        val q2 = OpenRouterResponseParser.parseExtractedQuery(fenced)
        assertEquals("토지", q2.title)
        assertEquals("박경리", q2.author)
        assertNull(q2.publisher)
    }

    @Test
    fun `rejects empty title in extracted json`() {
        assertThrows(IllegalStateException::class.java) {
            OpenRouterResponseParser.parseExtractedQuery("""{"title":"","author":"저자"}""")
        }
    }

    @Test
    fun `sends OpenRouter chat completions request with Bearer auth, base64 image, and fallback models`() = runTest {
        var capturedUrl = ""
        var capturedAuth = ""
        var capturedBody = ""
        val engine = MockEngine { request ->
            capturedUrl = request.url.toString()
            capturedAuth = request.headers[HttpHeaders.Authorization].orEmpty()
            capturedBody = (request.body as TextContent).text
            respond(
                content = """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "```json\n{\"title\":\"어린 왕자\",\"author\":\"생텍쥐페리\",\"publisher\":\"열린책들\"}\n```"
                          }
                        }
                      ]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val recognizer = OpenRouterCoverRecognizer(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "OR_TEST_KEY" },
            modelsProvider = { listOf("google/gemma-4-26b-a4b-it:free", "google/gemma-4-31b-it:free", "openrouter/free") }
        )

        val result = recognizer.extractBookQuery(byteArrayOf(1, 2, 3, 4))
        assertTrue(result.isSuccess)
        val extracted = result.getOrThrow()
        assertEquals("어린 왕자", extracted.title)
        assertEquals("생텍쥐페리", extracted.author)
        assertEquals("열린책들", extracted.publisher)

        assertEquals("https://openrouter.ai/api/v1/chat/completions", capturedUrl)
        assertEquals("Bearer OR_TEST_KEY", capturedAuth)
        assertTrue(capturedBody.contains("data:image/jpeg;base64,"))
        assertTrue(capturedBody.contains("google/gemma-4-26b-a4b-it:free"))
        assertTrue(capturedBody.contains("google/gemma-4-31b-it:free"))
        assertTrue(capturedBody.contains("openrouter/free"))
    }

    @Test
    fun `fails cleanly on blank api key, HTTP 429, and OpenRouter error payload`() = runTest {
        val noKey = OpenRouterCoverRecognizer(
            httpClient = HttpClientFactory.create(MockEngine { error("must not call") }),
            apiKeyProvider = { "" },
            modelsProvider = { listOf("google/gemma-4-26b-a4b-it:free") }
        )
        assertTrue(noKey.extractBookQuery(byteArrayOf(1)).isFailure)

        val rateLimited = OpenRouterCoverRecognizer(
            httpClient = HttpClientFactory.create(
                MockEngine {
                    respond(content = """{"error":{"code":429,"message":"Rate limited"}}""", status = HttpStatusCode.TooManyRequests)
                }
            ),
            apiKeyProvider = { "KEY" },
            modelsProvider = { listOf("google/gemma-4-26b-a4b-it:free") }
        )
        assertTrue(rateLimited.extractBookQuery(byteArrayOf(1)).isFailure)

        val errorPayload = OpenRouterCoverRecognizer(
            httpClient = HttpClientFactory.create(
                MockEngine {
                    respond(
                        content = """{"error":{"code":503,"message":"Provider overloaded"}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
            ),
            apiKeyProvider = { "KEY" },
            modelsProvider = { listOf("google/gemma-4-26b-a4b-it:free") }
        )
        assertTrue(errorPayload.extractBookQuery(byteArrayOf(1)).isFailure)
    }
}
