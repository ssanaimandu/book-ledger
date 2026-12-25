package com.bookledger.data.remote.homeserver

import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException

class HomeServerFirstBookLookupDataSourceTest {

    private val enabledConfig = HomeServerConfig(
        enabled = true,
        baseUrl = "https://bookledger.tail11f7a2.ts.net",
        apiToken = "secret-token",
        fallbackToDirectKeys = true
    )

    private fun makeClient(engine: MockEngine, cfg: HomeServerConfig): HomeServerClient =
        HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { cfg }
        )

    @Test
    fun usesHomeServerWhenConfiguredAndSkipsFallback() = runTest {
        var fallbackCalled = false
        val engine = MockEngine {
            respond(
                content = """{"isbn13":"9788966260959","title":"클린 코드","author":"로버트 마틴","totalPages":584,"sources":["nl","kyobo"],"cacheHit":true}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val ds = HomeServerFirstBookLookupDataSource(
            homeServerClient = makeClient(engine, enabledConfig),
            fallback = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
                    fallbackCalled = true
                    return Result.success(null)
                }
            },
            circuitBreaker = HomeServerCircuitBreaker(),
            configProvider = { enabledConfig }
        )

        val res = ds.findByIsbn("9788966260959")
        assertTrue(res.isSuccess)
        assertEquals("클린 코드", res.getOrNull()?.title)
        assertEquals(584, res.getOrNull()?.totalPages)
        assertFalse(fallbackCalled)
    }

    @Test
    fun returnsNullOn404WithoutCallingFallback() = runTest {
        var fallbackCalled = false
        val engine = MockEngine {
            respond(
                content = """{"detail":"not found"}""",
                status = HttpStatusCode.NotFound,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val cb = HomeServerCircuitBreaker()
        val ds = HomeServerFirstBookLookupDataSource(
            homeServerClient = makeClient(engine, enabledConfig),
            fallback = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
                    fallbackCalled = true
                    return Result.success(null)
                }
            },
            circuitBreaker = cb,
            configProvider = { enabledConfig }
        )

        val res = ds.findByIsbn("9780000000000")
        assertTrue(res.isSuccess)
        assertNull(res.getOrNull())
        assertFalse(fallbackCalled)
        assertEquals(CircuitState.CLOSED, cb.currentState())
    }

    @Test
    fun tripsCircuitAndFallsBackOnConnectError() = runTest {
        var fallbackCalls = 0
        var remoteCalls = 0
        val engine = MockEngine {
            remoteCalls++
            throw ConnectException("offline")
        }
        val cb = HomeServerCircuitBreaker(cooldownMs = 60_000L, clockMs = { 100L })
        val ds = HomeServerFirstBookLookupDataSource(
            homeServerClient = makeClient(engine, enabledConfig),
            fallback = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
                    fallbackCalls++
                    return Result.success(
                        BookMetadata(isbn13 = isbn13, title = "폴백 도서", author = "저자", source = BookSource.NATIONAL_LIBRARY)
                    )
                }
            },
            circuitBreaker = cb,
            configProvider = { enabledConfig }
        )

        // 1st call fails -> trips circuit -> fallback
        val first = ds.findByIsbn("9788966260959")
        assertEquals("폴백 도서", first.getOrNull()?.title)
        assertEquals(CircuitState.OPEN, cb.currentState())
        assertEquals(1, remoteCalls)
        assertEquals(1, fallbackCalls)

        // 2nd call skips remote completely while OPEN
        val second = ds.findByIsbn("9788966260959")
        assertEquals("폴백 도서", second.getOrNull()?.title)
        assertEquals(1, remoteCalls)
        assertEquals(2, fallbackCalls)
    }

    @Test
    fun skipsHomeServerWhenDisabled() = runTest {
        var remoteCalls = 0
        val disabled = enabledConfig.copy(enabled = false)
        val engine = MockEngine {
            remoteCalls++
            respond("{}", HttpStatusCode.OK)
        }
        val ds = HomeServerFirstBookLookupDataSource(
            homeServerClient = makeClient(engine, disabled),
            fallback = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> =
                    Result.success(BookMetadata(isbn13 = isbn13, title = "직접 조회", author = "저자"))
            },
            circuitBreaker = HomeServerCircuitBreaker(),
            configProvider = { disabled }
        )

        val res = ds.findByIsbn("9788966260959")
        assertEquals("직접 조회", res.getOrNull()?.title)
        assertEquals(0, remoteCalls)
    }
}
