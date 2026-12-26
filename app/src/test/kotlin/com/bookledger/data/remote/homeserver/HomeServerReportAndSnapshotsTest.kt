package com.bookledger.data.remote.homeserver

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
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeServerReportAndSnapshotsTest {

    private val cfg = HomeServerConfig(
        enabled = true,
        baseUrl = "https://bookledger.tail11f7a2.ts.net",
        apiToken = "secret-tok"
    )

    @Test
    fun generatesMonthlyReportAndListsSnapshots() = runTest {
        val engine = MockEngine { req ->
            when {
                req.url.encodedPath == "/api/reports/monthly" -> respond(
                    content = """{"yearMonth":"2026-12","cached":true,"modelUsed":"book-report-text","generatedAt":1000,"summary":"꾸준히 읽으셨습니다.","highlights":["총 584p"],"recommendations":[{"title":"리팩터링 2판","author":"마틴 파울러","reason":"추천"}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                req.url.encodedPath == "/api/backups" -> respond(
                    content = """{"userId":"default","snapshots":[{"userId":"default","filename":"bookledger_backup_20261225_223000.blbak","sourceMode":"manual","schemaVersion":2,"appVersion":"1.2.0-rc.1","bookCount":5,"sizeBytes":2048,"sha256":"abc","createdAt":1000}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond(
                    content = "BLBK-BYTES",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                )
            }
        }
        val client = HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { cfg }
        )

        val reportRes = client.generateMonthlyReport(MonthlyReportRequestDto(yearMonth = "2026-12", totalPages = 584))
        assertTrue(reportRes.isSuccess)
        assertTrue(reportRes.getOrThrow().cached)
        assertEquals("리팩터링 2판", reportRes.getOrThrow().recommendations.single().title)

        val listRes = client.listBackups()
        assertTrue(listRes.isSuccess)
        val snap = listRes.getOrThrow().single()
        assertEquals("bookledger_backup_20261225_223000.blbak", snap.filename)

        val dlRes = client.downloadBackupBytesByFilename(snap.filename)
        assertTrue(dlRes.isSuccess)
        assertEquals("BLBK-BYTES", dlRes.getOrThrow().toString(Charsets.UTF_8))
    }

    @Test
    fun fetchesClientConfigWithNlApiKey() = runTest {
        val engine = MockEngine { req ->
            assertEquals("/api/client-config", req.url.encodedPath)
            assertEquals("Bearer secret-tok", req.headers[HttpHeaders.Authorization])
            respond(
                content = """{"userId":"wife","nlApiKey":"server-nl-key-123"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val client = HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { cfg }
        )

        val res = client.fetchClientConfig()
        assertTrue(res.isSuccess)
        assertEquals("wife", res.getOrThrow().userId)
        assertEquals("server-nl-key-123", res.getOrThrow().nlApiKey)
    }

    @Test
    fun loginWithGoogleReturnsTokenAndSurfacesServerErrorDetail() = runTest {
        val okEngine = MockEngine { req ->
            assertEquals("/api/auth/google", req.url.encodedPath)
            respond(
                content = """{"userId":"wife","displayName":"아내","email":"wife@gmail.com","apiToken":"bl-wife-tok","nlApiKey":"nl-abc"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val okClient = HomeServerClient(
            httpClient = HttpClient(okEngine),
            visionHttpClient = HttpClient(okEngine),
            configProvider = { cfg }
        )
        val okRes = okClient.loginWithGoogle(cfg.baseUrl, "fake-id-token")
        assertTrue(okRes.isSuccess)
        assertEquals("wife", okRes.getOrThrow().userId)
        assertEquals("bl-wife-tok", okRes.getOrThrow().apiToken)
        assertEquals("nl-abc", okRes.getOrThrow().nlApiKey)

        val errEngine = MockEngine {
            respond(
                content = """{"detail":"등록되지 않은 Google 계정입니다 (x@gmail.com)."}""",
                status = HttpStatusCode.Forbidden,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val errClient = HomeServerClient(
            httpClient = HttpClient(errEngine),
            visionHttpClient = HttpClient(errEngine),
            configProvider = { cfg }
        )
        val errRes = errClient.loginWithGoogle(cfg.baseUrl, "fake-id-token")
        assertTrue(errRes.isFailure)
        assertTrue(errRes.exceptionOrNull()?.message?.contains("등록되지 않은 Google 계정") == true)
    }

    @Test
    fun syncsFamilyShelfAndLooksUpOwners() = runTest {
        val engine = MockEngine { req ->
            when (req.url.encodedPath) {
                "/api/family/shelf" -> respond(
                    content = """{"userId":"default","count":2}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                "/api/family/shelf/isbn/9788966260959" -> respond(
                    content = """{"isbn13":"9788966260959","owners":[{"userId":"wife","displayName":"아내"}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HomeServerClient(
            httpClient = HttpClient(engine),
            visionHttpClient = HttpClient(engine),
            configProvider = { cfg }
        )

        val syncRes = client.syncFamilyShelf(listOf("9788966260959", "9788960532403"))
        assertTrue(syncRes.isSuccess)
        assertEquals(2, syncRes.getOrThrow().count)

        val ownersRes = client.lookupFamilyOwners("9788966260959")
        assertTrue(ownersRes.isSuccess)
        assertEquals("아내", ownersRes.getOrThrow().single().displayName)
    }
}
