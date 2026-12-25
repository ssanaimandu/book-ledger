package com.bookledger.data.remote.openrouter

import com.bookledger.domain.lookup.ExtractedBookQuery
import kotlinx.serialization.json.Json

object OpenRouterResponseParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val codeFenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)\\s*```", RegexOption.IGNORE_CASE)

    fun parseChatResponse(rawResponseJson: String): ExtractedBookQuery {
        val response = json.decodeFromString(OpenRouterChatResponse.serializer(), rawResponseJson)
        if (response.error != null) {
            throw IllegalStateException(
                "OpenRouter 오류 (${response.error.code ?: "ERR"}): ${response.error.message.orEmpty()}"
            )
        }
        val content = response.choices.firstOrNull()?.message?.content
            ?: throw IllegalStateException("OpenRouter 응답에 내용이 없습니다.")
        return parseExtractedQuery(content)
    }

    fun parseExtractedQuery(content: String): ExtractedBookQuery {
        val jsonCandidate = extractJsonObject(content)
        val dto = json.decodeFromString(ExtractedBookQueryDto.serializer(), jsonCandidate)
        val title = dto.title.trim()
        if (title.isEmpty()) {
            throw IllegalStateException("표지에서 도서 제목을 인식하지 못했습니다.")
        }
        return ExtractedBookQuery(
            title = title,
            author = dto.author?.trim()?.takeIf { it.isNotEmpty() },
            publisher = dto.publisher?.trim()?.takeIf { it.isNotEmpty() }
        )
    }

    private fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val fenced = codeFenceRegex.find(trimmed)?.groupValues?.get(1)?.trim()
        val source = fenced ?: trimmed
        val start = source.indexOf('{')
        val end = source.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return source.substring(start, end + 1)
        }
        return source
    }
}
