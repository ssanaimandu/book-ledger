package com.bookledger.domain.logic

import java.net.URI
import java.net.URLDecoder

data class HomeServerQrPayload(
    val baseUrl: String,
    val apiToken: String,
    val userId: String? = null
)

object HomeServerQrParser {
    fun parse(raw: String): HomeServerQrPayload? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("bookledger://setup?", ignoreCase = true)) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val query = uri.rawQuery ?: return null
        val params = query.split("&").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val key = URLDecoder.decode(part.substring(0, idx), Charsets.UTF_8.name())
            val value = URLDecoder.decode(part.substring(idx + 1), Charsets.UTF_8.name())
            key to value
        }.toMap()

        val url = params["url"]?.trim()?.trimEnd('/').orEmpty()
        val token = params["token"]?.trim().orEmpty()
        if (!url.startsWith("https://", ignoreCase = true) || token.isEmpty()) return null

        return HomeServerQrPayload(
            baseUrl = url,
            apiToken = token,
            userId = params["user"]?.trim()?.takeIf { it.isNotEmpty() }
        )
    }
}
