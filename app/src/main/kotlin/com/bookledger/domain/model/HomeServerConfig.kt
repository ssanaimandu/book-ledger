package com.bookledger.domain.model

data class HomeServerConfig(
    val enabled: Boolean = false,
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiToken: String = "",
    val autoBackupEnabled: Boolean = false,
    val fallbackToDirectKeys: Boolean = true
) {
    val normalizedBaseUrl: String
        get() = baseUrl.trim().ifBlank { DEFAULT_BASE_URL }.trimEnd('/')

    val hasValidHttpsUrl: Boolean
        get() = normalizedBaseUrl.startsWith("https://", ignoreCase = true) &&
            normalizedBaseUrl.length > "https://".length

    val isConfigured: Boolean
        get() = enabled && hasValidHttpsUrl && apiToken.trim().isNotEmpty()

    companion object {
        const val DEFAULT_BASE_URL = "https://bookledger.tail11f7a2.ts.net"
        const val GOOGLE_WEB_CLIENT_ID =
            "994423241181-p0lfalpfak9j3mrercgvfi6shvpsk6u3.apps.googleusercontent.com"
    }
}
