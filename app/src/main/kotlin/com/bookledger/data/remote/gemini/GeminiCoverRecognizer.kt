package com.bookledger.data.remote.gemini

import com.bookledger.data.remote.openrouter.OpenRouterResponseParser
import com.bookledger.domain.lookup.BookCoverRecognizer
import com.bookledger.domain.lookup.ExtractedBookQuery
import com.bookledger.domain.model.RecognitionSettingsHelper
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

class GeminiCoverRecognizer(
    private val httpClient: HttpClient,
    private val apiKeyProvider: suspend () -> String,
    private val modelsProvider: suspend () -> List<String> = { DEFAULT_MODELS }
) : BookCoverRecognizer {

    private val requestJson = Json {
        encodeDefaults = true
        explicitNulls = false
    }
    private val responseJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun isConfigured(): Boolean = apiKeyProvider().trim().isNotEmpty()

    override suspend fun extractBookQuery(jpegBytes: ByteArray): Result<ExtractedBookQuery> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return Result.failure(
                IllegalStateException("Google AI Studio API 키(GEMINI_API_KEY)가 설정되지 않았습니다.")
            )
        }
        val models = modelsProvider()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { DEFAULT_MODELS }

        val base64 = Base64.getEncoder().encodeToString(jpegBytes)
        var lastError: Throwable? = null

        for (model in models) {
            val result = callModel(apiKey, model, base64)
            if (result.isSuccess) return result
            lastError = result.exceptionOrNull()
        }

        return Result.failure(lastError ?: IllegalStateException("Gemini 모델 호출에 실패했습니다."))
    }

    private suspend fun callModel(
        apiKey: String,
        model: String,
        base64: String
    ): Result<ExtractedBookQuery> = runCatching {
        val isGemma = model.startsWith("gemma", ignoreCase = true)
        val requestBody = GeminiGenerateContentRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(text = EXTRACTION_PROMPT),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "image/jpeg",
                                data = base64
                            )
                        )
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                responseMimeType = if (isGemma) null else "application/json",
                temperature = 0.0
            )
        )
        val url = "$BASE_URL/models/$model:generateContent"
        val response = httpClient.post(url) {
            header("x-goog-api-key", apiKey)
            contentType(ContentType.Application.Json)
            setBody(requestJson.encodeToString(requestBody))
        }
        val bodyText = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val message = if (response.status.value == 429) {
                "Gemini 무료 한도(429)에 도달했습니다. ($model)"
            } else {
                "Gemini API 오류 (HTTP ${response.status.value}, $model)"
            }
            throw IllegalStateException(message)
        }
        val parsed = responseJson.decodeFromString(GeminiGenerateContentResponse.serializer(), bodyText)
        if (parsed.error != null) {
            throw IllegalStateException("Gemini 오류 (${parsed.error.code ?: "ERR"}): ${parsed.error.message.orEmpty()}")
        }
        val text = parsed.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
            ?: throw IllegalStateException("Gemini 응답에 결과가 없습니다. ($model)")
        OpenRouterResponseParser.parseExtractedQuery(text)
    }

    companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        val DEFAULT_MODELS = RecognitionSettingsHelper.DEFAULT_GEMINI_MODELS
        private const val EXTRACTION_PROMPT =
            """이 책 표지 이미지에서 도서의 본 제목, 저자, 출판사를 추출하세요. 홍보 문구("베스트셀러", "100만 부 돌파" 등), 띠지 문구, 부제는 제외하고 아래 JSON 형식만 출력하세요.
{"title":"제목","author":"저자 또는 null","publisher":"출판사 또는 null"}"""
    }
}
