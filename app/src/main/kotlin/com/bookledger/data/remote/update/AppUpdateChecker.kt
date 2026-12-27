package com.bookledger.data.remote.update

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GitHubReleaseAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val assets: List<GitHubReleaseAssetDto> = emptyList()
)

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val releaseNotes: String,
    val downloadUrl: String,
    val releasePageUrl: String,
    val publishedAt: String
)

object AppVersionComparator {
    private data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String?
    )

    private fun parse(raw: String): ParsedVersion {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val parts = cleaned.split("-", limit = 2)
        val nums = parts[0].split(".")
        return ParsedVersion(
            major = nums.getOrNull(0)?.toIntOrNull() ?: 0,
            minor = nums.getOrNull(1)?.toIntOrNull() ?: 0,
            patch = nums.getOrNull(2)?.toIntOrNull() ?: 0,
            preRelease = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * Returns true if [latest] is strictly newer than [current].
     */
    fun isNewer(latest: String, current: String): Boolean {
        val l = parse(latest)
        val c = parse(current)
        if (l.major != c.major) return l.major > c.major
        if (l.minor != c.minor) return l.minor > c.minor
        if (l.patch != c.patch) return l.patch > c.patch
        // Stable release is newer than pre-release of the same version
        if (l.preRelease == null && c.preRelease != null) return true
        if (l.preRelease != null && c.preRelease == null) return false
        return (l.preRelease ?: "") > (c.preRelease ?: "")
    }
}

class AppUpdateChecker(
    private val httpClient: HttpClient,
    private val owner: String = "ssanaimandu",
    private val repo: String = "book-ledger"
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkLatestRelease(currentVersion: String): Result<AppUpdateInfo> = runCatching {
        val url = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val response = httpClient.get(url) {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.UserAgent, "BookLedger-Android/$currentVersion")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("GitHub 릴리즈 조회 실패 (HTTP ${response.status.value})")
        }
        val rawBody: String = response.body()
        val dto = json.decodeFromString(GitHubReleaseDto.serializer(), rawBody)
        val latest = dto.tagName.trim().ifBlank { dto.name.trim() }
        require(latest.isNotEmpty()) { "최신 버전 정보를 찾을 수 없습니다." }

        val apkUrl = dto.assets
            .firstOrNull { it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank() }
            ?.browserDownloadUrl
            ?: dto.htmlUrl

        AppUpdateInfo(
            currentVersion = currentVersion,
            latestVersion = latest.removePrefix("v").removePrefix("V"),
            hasUpdate = AppVersionComparator.isNewer(latest = latest, current = currentVersion),
            releaseNotes = dto.body.trim(),
            downloadUrl = apkUrl,
            releasePageUrl = dto.htmlUrl.ifBlank { "https://github.com/$owner/$repo/releases/latest" },
            publishedAt = dto.publishedAt
        )
    }
}
