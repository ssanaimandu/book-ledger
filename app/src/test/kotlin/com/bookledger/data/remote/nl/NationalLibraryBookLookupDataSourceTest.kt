package com.bookledger.data.remote.nl

import com.bookledger.data.remote.HttpClientFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NationalLibraryBookLookupDataSourceTest {

    private val okJson = """
        {
          "TOTAL_COUNT": "1",
          "PAGE_NO": "1",
          "docs": [
            {
              "TITLE": "토지",
              "AUTHOR": "박경리",
              "PUBLISHER": "마로니에북스",
              "PUBLISH_DATE": "20120820",
              "EA_ISBN": "9788960532403",
              "PAGE": "392쪽",
              "SUBJECT": "813"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `sends exact Seoji API query parameters`() = runTest {
        var capturedUrl = ""
        val engine = MockEngine { request ->
            capturedUrl = request.url.toString()
            respond(
                content = okJson,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "NL_TEST_KEY" }
        )

        val result = source.findByIsbn("9788960532403")
        assertTrue(result.isSuccess)
        assertEquals("토지", result.getOrNull()?.title)
        assertEquals(392, result.getOrNull()?.totalPages)
        assertEquals("문학", result.getOrNull()?.categoryL1)
        assertTrue(capturedUrl.startsWith("https://www.nl.go.kr/seoji/SearchApi.do"))
        assertTrue(capturedUrl.contains("cert_key=NL_TEST_KEY"))
        assertTrue(capturedUrl.contains("result_style=json"))
        assertTrue(capturedUrl.contains("page_no=1"))
        assertTrue(capturedUrl.contains("page_size=1"))
        assertTrue(capturedUrl.contains("isbn=9788960532403"))
    }

    @Test
    fun `treats HTTP 200 with ERROR body as failure`() = runTest {
        val engine = MockEngine {
            respond(
                content = """{"RESULT":"ERROR","ERR_CODE":"010","ERR_MESSAGE":"인증키 정보가 없습니다."}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "BAD_KEY" }
        )
        assertTrue(source.findByIsbn("9788960532403").isFailure)
    }

    @Test
    fun `retries once on 500 server error`() = runTest {
        var attempts = 0
        val engine = MockEngine {
            attempts++
            if (attempts == 1) {
                respond(content = "fail", status = HttpStatusCode.InternalServerError)
            } else {
                respond(
                    content = okJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            }
        }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "NL_TEST_KEY" }
        )
        val result = source.findByIsbn("9788960532403")
        assertEquals(2, attempts)
        assertTrue(result.isSuccess)
    }

    @Test
    fun `fails cleanly when API key is blank`() = runTest {
        val engine = MockEngine { error("Should not call network") }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "" }
        )
        assertTrue(source.findByIsbn("9788960532403").isFailure)
    }

    @Test
    fun `returns success null when docs is empty`() = runTest {
        val engine = MockEngine {
            respond(
                content = """{"TOTAL_COUNT":"0","docs":[]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "NL_TEST_KEY" }
        )
        val result = source.findByIsbn("9788960532403")
        assertTrue(result.isSuccess)
        assertNull(result.getOrNull())
    }

    @Test
    fun `searchByQuery retries with title only when title plus author returns empty`() = runTest {
        val capturedUrls = mutableListOf<String>()
        val engine = MockEngine { request ->
            val url = request.url.toString()
            capturedUrls += url
            val body = if (url.contains("author=")) {
                """{"TOTAL_COUNT":"0","docs":[]}"""
            } else {
                okJson
            }
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val source = NationalLibraryBookLookupDataSource(
            httpClient = HttpClientFactory.create(engine),
            apiKeyProvider = { "NL_TEST_KEY" }
        )

        val result = source.searchByQuery(title = "토지", author = "박경리 지음", limit = 10)
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals(2, capturedUrls.size)
        assertTrue(capturedUrls[0].contains("title="))
        assertTrue(capturedUrls[0].contains("author="))
        assertTrue(!capturedUrls[1].contains("author="))
    }
}
