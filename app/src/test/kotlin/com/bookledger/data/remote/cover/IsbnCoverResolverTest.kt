package com.bookledger.data.remote.cover

import com.bookledger.data.remote.HttpClientFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class IsbnCoverResolverTest {

    @Test
    fun `returns Kyobo cover URL when HEAD returns 200 image and skips Open Library`() = runTest {
        val calls = mutableListOf<Pair<HttpMethod, String>>()
        val engine = MockEngine { request ->
            calls += request.method to request.url.toString()
            respond(
                content = "",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Image.JPEG.toString())
            )
        }
        val resolver = IsbnCoverResolver(HttpClientFactory.create(engine))

        val url = resolver.resolveCoverUrl("9788966260959")
        assertEquals("https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/9788966260959.jpg", url)
        assertEquals(1, calls.size)
        assertEquals(HttpMethod.Head, calls.first().first)
    }

    @Test
    fun `falls back to Open Library when Kyobo returns 404`() = runTest {
        val calls = mutableListOf<String>()
        val engine = MockEngine { request ->
            val u = request.url.toString()
            calls += u
            if (u.contains("kyobobook")) {
                respond(content = "", status = HttpStatusCode.NotFound)
            } else {
                respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Image.JPEG.toString())
                )
            }
        }
        val resolver = IsbnCoverResolver(HttpClientFactory.create(engine))

        val url = resolver.resolveCoverUrl("9780132350884")
        assertEquals("https://covers.openlibrary.org/b/isbn/9780132350884-L.jpg?default=false", url)
        assertEquals(2, calls.size)
    }

    @Test
    fun `returns null when both CDNs return 404 or non-image content`() = runTest {
        val engine = MockEngine { request ->
            if (request.url.toString().contains("kyobobook")) {
                respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString())
                )
            } else {
                respond(content = "", status = HttpStatusCode.NotFound)
            }
        }
        val resolver = IsbnCoverResolver(HttpClientFactory.create(engine))

        assertNull(resolver.resolveCoverUrl("9791162245620"))
        assertNull(resolver.resolveCoverUrl(""))
    }
}
