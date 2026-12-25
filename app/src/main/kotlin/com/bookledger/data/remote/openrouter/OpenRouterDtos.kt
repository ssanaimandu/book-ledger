package com.bookledger.data.remote.openrouter

import kotlinx.serialization.Serializable

@Serializable
data class OpenRouterChatRequest(
    val models: List<String>,
    val messages: List<OpenRouterMessage>,
    val temperature: Double = 0.0
)

@Serializable
data class OpenRouterMessage(
    val role: String,
    val content: List<OpenRouterContentPart>
)

@Serializable
data class OpenRouterContentPart(
    val type: String,
    val text: String? = null,
    val image_url: OpenRouterImageUrl? = null
)

@Serializable
data class OpenRouterImageUrl(
    val url: String
)

@Serializable
data class OpenRouterChatResponse(
    val choices: List<OpenRouterChoice> = emptyList(),
    val error: OpenRouterError? = null
)

@Serializable
data class OpenRouterChoice(
    val message: OpenRouterResponseMessage? = null
)

@Serializable
data class OpenRouterResponseMessage(
    val content: String? = null
)

@Serializable
data class OpenRouterError(
    val code: Int? = null,
    val message: String? = null
)

@Serializable
data class ExtractedBookQueryDto(
    val title: String = "",
    val author: String? = null,
    val publisher: String? = null
)
