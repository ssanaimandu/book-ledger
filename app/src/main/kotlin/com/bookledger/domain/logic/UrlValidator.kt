package com.bookledger.domain.logic

import java.net.URI
import java.net.URISyntaxException

object UrlValidator {

    fun isValidWebUrl(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        return try {
            val uri = URI(value)
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: URISyntaxException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun normalizeToHttps(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
    }
}
