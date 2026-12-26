package com.bookledger.data.remote.homeserver

import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.HomeServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class HomeServerClient(
    private val httpClient: HttpClient,
    private val visionHttpClient: HttpClient,
    private val configProvider: suspend () -> HomeServerConfig
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getConfig(): HomeServerConfig = configProvider()

    suspend fun checkHealth(overrideConfig: HomeServerConfig? = null): Result<HomeServerHealthDto> =
        runCatching {
            val cfg = overrideConfig ?: configProvider()
            require(cfg.hasValidHttpsUrl) { "서버 주소는 https:// 로 시작해야 합니다." }
            val token = cfg.apiToken.trim()
            val response = httpClient.get("${cfg.normalizedBaseUrl}/api/health") {
                if (token.isNotEmpty()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            ensureSuccess(response)
            json.decodeFromString(HomeServerHealthDto.serializer(), response.bodyAsText())
        }

    suspend fun fetchClientConfig(
        overrideConfig: HomeServerConfig? = null
    ): Result<HomeServerClientConfigDto> = runCatching {
        val cfg = overrideConfig ?: requireConfiguredConfig()
        require(cfg.hasValidHttpsUrl && cfg.apiToken.trim().isNotEmpty()) {
            "홈서버 주소와 토큰이 필요합니다."
        }
        val response = httpClient.get("${cfg.normalizedBaseUrl}/api/client-config") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerClientConfigDto.serializer(), response.bodyAsText())
    }

    suspend fun loginWithGoogle(
        baseUrl: String,
        idToken: String
    ): Result<GoogleAuthResponseDto> = runCatching {
        val normalizedUrl = baseUrl.trim().ifBlank { HomeServerConfig.DEFAULT_BASE_URL }.trimEnd('/')
        require(normalizedUrl.startsWith("https://", ignoreCase = true) && normalizedUrl.length > "https://".length) {
            "서버 주소는 https:// 로 시작해야 합니다."
        }
        val response = httpClient.post("$normalizedUrl/api/auth/google") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(GoogleAuthRequestDto.serializer(), GoogleAuthRequestDto(idToken = idToken)))
        }
        if (!response.status.isSuccess()) {
            val rawBody = runCatching { response.bodyAsText() }.getOrDefault("")
            val jsonObj = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
            val code = jsonObj?.get("code")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val email = jsonObj?.get("email")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val googleName = jsonObj?.get("googleName")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val serverDetail = jsonObj?.get("detail")?.jsonPrimitive?.contentOrNull
            val message = serverDetail?.takeIf { it.isNotBlank() }
                ?: "Google 로그인 실패 (HTTP ${response.status.value})"
            if (response.status == HttpStatusCode.Forbidden && code != null) {
                throw HomeServerGoogleAuthException(
                    statusCode = response.status.value,
                    code = code,
                    email = email,
                    googleName = googleName,
                    message = message
                )
            }
            throw HomeServerHttpException(
                statusCode = response.status.value,
                message = message
            )
        }
        json.decodeFromString(GoogleAuthResponseDto.serializer(), response.bodyAsText())
    }

    suspend fun submitGoogleRegistrationRequest(
        baseUrl: String,
        idToken: String,
        displayName: String,
        note: String
    ): Result<GoogleRegistrationResponseDto> = runCatching {
        val normalizedUrl = baseUrl.trim().ifBlank { HomeServerConfig.DEFAULT_BASE_URL }.trimEnd('/')
        require(normalizedUrl.startsWith("https://", ignoreCase = true) && normalizedUrl.length > "https://".length) {
            "서버 주소는 https:// 로 시작해야 합니다."
        }
        val response = httpClient.post("$normalizedUrl/api/auth/google/register-request") {
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    GoogleRegistrationRequestDto.serializer(),
                    GoogleRegistrationRequestDto(
                        idToken = idToken,
                        displayName = displayName,
                        note = note
                    )
                )
            )
        }
        if (!response.status.isSuccess()) {
            val rawBody = runCatching { response.bodyAsText() }.getOrDefault("")
            val serverDetail = runCatching {
                json.parseToJsonElement(rawBody).jsonObject["detail"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            val message = serverDetail?.takeIf { it.isNotBlank() }
                ?: "가입 신청 실패 (HTTP ${response.status.value})"
            throw HomeServerHttpException(
                statusCode = response.status.value,
                message = message
            )
        }
        json.decodeFromString(GoogleRegistrationResponseDto.serializer(), response.bodyAsText())
    }

    suspend fun syncFamilyShelf(isbns: List<String>): Result<FamilyShelfSyncResponseDto> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = httpClient.put("${cfg.normalizedBaseUrl}/api/family/shelf") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    FamilyShelfSyncRequestDto.serializer(),
                    FamilyShelfSyncRequestDto(isbns = isbns.distinct())
                )
            )
        }
        ensureSuccess(response)
        json.decodeFromString(FamilyShelfSyncResponseDto.serializer(), response.bodyAsText())
    }

    suspend fun lookupFamilyOwners(isbn13: String): Result<List<FamilyOwnerDto>> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = httpClient.get("${cfg.normalizedBaseUrl}/api/family/shelf/isbn/$isbn13") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        json.decodeFromString(FamilyIsbnLookupResponseDto.serializer(), response.bodyAsText()).owners
    }

    suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = httpClient.get("${cfg.normalizedBaseUrl}/api/books/isbn/$isbn13") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        if (response.status == HttpStatusCode.NotFound) {
            return@runCatching null
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerBookDto.serializer(), response.bodyAsText()).toBookMetadata()
    }

    suspend fun searchByQuery(
        title: String,
        author: String? = null,
        limit: Int = 10
    ): Result<List<BookMetadata>> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = httpClient.get("${cfg.normalizedBaseUrl}/api/books/search") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
            parameter("q", title.trim())
            if (!author.isNullOrBlank()) {
                parameter("author", author.trim())
            }
            parameter("limit", limit.coerceIn(1, 20))
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerSearchResponseDto.serializer(), response.bodyAsText())
            .items
            .map { it.toBookMetadata() }
    }

    suspend fun recognizeCoverOneStop(jpegBytes: ByteArray): Result<HomeServerCoverResult> =
        runCatching {
            val cfg = requireConfiguredConfig()
            val response = visionHttpClient.post("${cfg.normalizedBaseUrl}/api/books/recognize-cover") {
                header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append(
                                key = "image",
                                value = jpegBytes,
                                headers = Headers.build {
                                    append(HttpHeaders.ContentType, "image/jpeg")
                                    append(HttpHeaders.ContentDisposition, "filename=\"cover.jpg\"")
                                }
                            )
                        }
                    )
                )
            }
            ensureSuccess(response)
            val parsed = json.decodeFromString(
                HomeServerRecognizeCoverResponseDto.serializer(),
                response.bodyAsText()
            )
            HomeServerCoverResult(
                extractedQuery = parsed.extractedQuery.toExtractedBookQuery(),
                modelUsed = parsed.modelUsed,
                candidates = parsed.candidates.map { it.toBookMetadata() }
            )
        }

    suspend fun uploadBackup(
        rawJson: String,
        mode: String = "manual"
    ): Result<HomeServerBackupSnapshotDto> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.post("${cfg.normalizedBaseUrl}/api/backups") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
            parameter("mode", mode)
            contentType(ContentType.Application.Json)
            setBody(rawJson)
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerBackupSnapshotDto.serializer(), response.bodyAsText())
    }

    suspend fun downloadLatestBackup(): Result<String> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.get("${cfg.normalizedBaseUrl}/api/backups/latest") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        response.bodyAsText()
    }

    suspend fun uploadEncryptedBackup(
        bytes: ByteArray,
        bookCount: Int,
        schemaVersion: Int,
        appVersion: String,
        mode: String = "manual"
    ): Result<HomeServerBackupSnapshotDto> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.post("${cfg.normalizedBaseUrl}/api/backups") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
            header("X-BookLedger-Book-Count", bookCount.toString())
            header("X-BookLedger-Schema-Version", schemaVersion.toString())
            header("X-BookLedger-App-Version", appVersion)
            parameter("mode", mode)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerBackupSnapshotDto.serializer(), response.bodyAsText())
    }

    suspend fun downloadLatestBackupBytes(): Result<ByteArray> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.get("${cfg.normalizedBaseUrl}/api/backups/latest") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        response.readRawBytes()
    }

    suspend fun listBackups(): Result<List<HomeServerBackupSnapshotDto>> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = httpClient.get("${cfg.normalizedBaseUrl}/api/backups") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        json.decodeFromString(HomeServerBackupListResponseDto.serializer(), response.bodyAsText()).snapshots
    }

    suspend fun downloadBackupBytesByFilename(filename: String): Result<ByteArray> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.get("${cfg.normalizedBaseUrl}/api/backups/$filename") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
        }
        ensureSuccess(response)
        response.readRawBytes()
    }

    suspend fun generateMonthlyReport(
        requestDto: MonthlyReportRequestDto
    ): Result<MonthlyReportResponseDto> = runCatching {
        val cfg = requireConfiguredConfig()
        val response = visionHttpClient.post("${cfg.normalizedBaseUrl}/api/reports/monthly") {
            header(HttpHeaders.Authorization, "Bearer ${cfg.apiToken.trim()}")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(MonthlyReportRequestDto.serializer(), requestDto))
        }
        ensureSuccess(response)
        json.decodeFromString(MonthlyReportResponseDto.serializer(), response.bodyAsText())
    }

    private suspend fun requireConfiguredConfig(): HomeServerConfig {
        val cfg = configProvider()
        if (!cfg.isConfigured) {
            throw IllegalStateException("홈서버가 설정되지 않았습니다.")
        }
        return cfg
    }

    private suspend fun ensureSuccess(response: HttpResponse) {
        if (response.status.isSuccess()) return
        if (response.status == HttpStatusCode.Unauthorized) {
            throw HomeServerAuthException()
        }
        val body = runCatching { response.bodyAsText() }.getOrDefault("")
        val detail = body.take(160).ifBlank { response.status.description }
        throw HomeServerHttpException(
            statusCode = response.status.value,
            message = "홈서버 오류 (HTTP ${response.status.value}): $detail"
        )
    }
}
