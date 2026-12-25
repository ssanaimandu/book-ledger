package com.bookledger.data.remote.gemini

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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GeminiCoverRecognizerTest {

    private val okResponseJson = """
        {
          "candidates": [
            {
              "content": {
                "parts": [
                  {
                    "text": "{\"title\":\"클린 코드\",\"author\":\"로버트 C. 마틴\",\"publisher\":\"인사이트\"}"
                  }
                ]
              }
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `uses gemini-flash-latest by default with x-goog-api-key header, base64 inline_data, and json mime type`() = runTest {
        var capturedUrl = ""
        var capturedKey = ""
        var capturedBody = ""
        val engine = MockEngine { request ->
            capturedUrl = request.url.toString()
            capturedKey = request.headers["x-goog-api-key"].orEmpty()
            capturedBody = (request.body as TextContent).text
            respond(
                content = okResponseJson,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val recognizer = GeminiCoverRecognizer(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "GEM_KEY" }
        )

        val result = recognizer.extractBookQuery(byteArrayOf(1, 2, 3, 4))
        assertTrue(result.isSuccess)
        val extracted = result.getOrThrow()
        assertEquals("클린 코드", extracted.title)
        assertEquals("로버트 C. 마틴", extracted.author)
        assertEquals("인사이트", extracted.publisher)

        assertTrue(capturedUrl.startsWith("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"))
        assertEquals("GEM_KEY", capturedKey)
        assertTrue(capturedBody.contains("inline_data"))
        assertTrue(capturedBody.contains("image/jpeg"))
        assertTrue(capturedBody.contains("application/json"))
    }

    @Test
    fun `falls back from latest Flash to Flash-Lite to Gemma and omits responseMimeType for Gemma`() = runTest {
        val calledUrls = mutableListOf<String>()
        val bodiesByModel = mutableMapOf<String, String>()
        val engine = MockEngine { request ->
            val url = request.url.toString()
            calledUrls += url
            val body = (request.body as TextContent).text
            bodiesByModel[url] = body
            if (url.contains("gemma-4-26b-a4b-it")) {
                respond(
                    content = okResponseJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            } else {
                respond(content = "quota exceeded", status = HttpStatusCode.TooManyRequests)
            }
        }
        val recognizer = GeminiCoverRecognizer(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "GEM_KEY" }
        )

        val result = recognizer.extractBookQuery(byteArrayOf(1, 2, 3, 4))
        assertTrue(result.isSuccess)
        assertEquals(3, calledUrls.size)
        assertTrue(calledUrls[0].contains("gemini-flash-latest"))
        assertTrue(calledUrls[1].contains("gemini-flash-lite-latest"))
        assertTrue(calledUrls[2].contains("gemma-4-26b-a4b-it"))
        assertTrue(bodiesByModel[calledUrls[0]]!!.contains("responseMimeType"))
        assertFalse(bodiesByModel[calledUrls[2]]!!.contains("responseMimeType"))
    }

    @Test
    fun `fails cleanly on blank key, HTTP 429, and empty candidates`() = runTest {
        val noKey = GeminiCoverRecognizer(
            httpClient = HttpClientFactory.create(MockEngine { error("must not call") }),
            apiKeyProvider = { "" }
        )
        assertFalse(noKey.isConfigured())
        assertTrue(noKey.extractBookQuery(byteArrayOf(1)).isFailure)

        val rateLimited = GeminiCoverRecognizer(
            httpClient = HttpClientFactory.create(
                MockEngine { respond(content = "quota", status = HttpStatusCode.TooManyRequests) }
            ),
            apiKeyProvider = { "GEM_KEY" }
        )
        assertTrue(rateLimited.extractBookQuery(byteArrayOf(1)).isFailure)

        val emptyCandidates = GeminiCoverRecognizer(
            httpClient = HttpClientFactory.create(
                MockEngine {
                    respond(
                        content = """{"candidates":[]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
            ),
            apiKeyProvider = { "GEM_KEY" },
            modelsProvider = { listOf("gemini-flash-latest") }
        )
        assertTrue(emptyCandidates.extractBookQuery(byteArrayOf(1)).isFailure)
    }
}
