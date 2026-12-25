package com.bookledger.data.remote.openrouter

import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.ExtractedBookQuery
import com.bookledger.domain.model.RecognitionSettingsHelper
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

class OpenRouterCoverRecognizer(
    private val httpClient: HttpClient,
    private val apiKeyProvider: suspend () -> String,
    private val modelsProvider: suspend () -> List<String> = { DEFAULT_MODELS }
) : BookCoverRecognizer {

    private val json = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    override suspend fun isConfigured(): Boolean = apiKeyProvider().trim().isNotEmpty()

    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return Result.failure(
                IllegalStateException("OpenRouter API 키(OPENROUTER_API_KEY)가 설정되지 않았습니다.")
            )
        }
        return runCatching {
            val models = modelsProvider()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .ifEmpty { DEFAULT_MODELS }

            val base64 = Base64.getEncoder().encodeToString(jpegBytes)
            val requestBody = OpenRouterChatRequest(
                models = models,
                messages = listOf(
                    OpenRouterMessage(
                        role = "user",
                        content = listOf(
                            OpenRouterContentPart(type = "text", text = EXTRACTION_PROMPT),
                            OpenRouterContentPart(
                                type = "image_url",
                                image_url = OpenRouterImageUrl(url = "data:image/jpeg;base64,$base64")
                            )
                        )
                    )
                ),
                temperature = 0.0
            )
            val response = httpClient.post(ENDPOINT_URL) {
                header(HttpHeaders.Authorization, "Bearer $apiKey")
                header("HTTP-Referer", "https://github.com/bookledger")
                header("X-Title", "BookLedger")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(requestBody))
            }
            val bodyText = response.bodyAsText()
            if (!response.status.isSuccess()) {
                val hint = if (response.status.value == 429) {
                    "무료 모델 요청 한도(429)에 도달했습니다. 잠시 후 다시 시도해 주세요."
                } else {
                    "OpenRouter 오류 (HTTP ${response.status.value})"
                }
                throw IllegalStateException(hint)
            }
            OpenRouterResponseParser.parseChatResponse(bodyText)
        }
    }

    companion object {
        const val ENDPOINT_URL = "https://openrouter.ai/api/v1/chat/completions"
        val DEFAULT_MODELS = RecognitionSettingsHelper.DEFAULT_OPENROUTER_MODELS
        private const val EXTRACTION_PROMPT =
            """이 책 표지 이미지에서 도서의 본 제목, 저자, 출판사를 추출하세요. 홍보 문구("베스트셀러", "100만 부 돌파" 등), 띠지 문구, 부제는 제외하고 아래 JSON 형식만 출력하세요. 다른 설명은 쓰지 마세요.
{"title":"제목","author":"저자 또는 null","publisher":"출판사 또는 null"}"""
    }
}
