package com.bookledger.data.remote.update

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
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun versionComparatorHandlesSemVerAndPreReleases() {
        assertTrue(AppVersionComparator.isNewer("v1.5.0", "1.4.1"))
        assertTrue(AppVersionComparator.isNewer("1.4.2", "1.4.1"))
        assertTrue(AppVersionComparator.isNewer("1.4.1", "1.4.1-rc.2"))
        assertFalse(AppVersionComparator.isNewer("v1.4.1", "1.4.1"))
        assertFalse(AppVersionComparator.isNewer("1.4.0", "1.4.1"))
        assertFalse(AppVersionComparator.isNewer("1.4.1-rc.3", "1.4.1"))
    }

    @Test
    fun parsesLatestReleaseAndPrefersApkAssetUrl() = runTest {
        val engine = MockEngine {
            respond(
                content = """
                    {
                      "tag_name": "v1.5.0",
                      "name": "BookLedger v1.5.0",
                      "body": "- 표지 그리드 뷰\n- 소장 형태 필터",
                      "html_url": "https://github.com/ssanaimandu/book-ledger/releases/tag/v1.5.0",
                      "published_at": "2026-12-27T04:00:00Z",
                      "assets": [
                        {
                          "name": "app-release.apk",
                          "browser_download_url": "https://github.com/ssanaimandu/book-ledger/releases/download/v1.5.0/app-release.apk"
                        }
                      ]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val checker = AppUpdateChecker(httpClient = HttpClient(engine))
        val info = checker.checkLatestRelease(currentVersion = "1.4.1").getOrThrow()

        assertTrue(info.hasUpdate)
        assertEquals("1.5.0", info.latestVersion)
        assertEquals(
            "https://github.com/ssanaimandu/book-ledger/releases/download/v1.5.0/app-release.apk",
            info.downloadUrl
        )
        assertTrue(info.releaseNotes.contains("표지 그리드 뷰"))
    }

    @Test
    fun returnsFailureOnHttpError() = runTest {
        val engine = MockEngine {
            respond("rate limit exceeded", HttpStatusCode.Forbidden)
        }
        val checker = AppUpdateChecker(httpClient = HttpClient(engine))
        val result = checker.checkLatestRelease(currentVersion = "1.4.1")
        assertTrue(result.isFailure)
    }
}
