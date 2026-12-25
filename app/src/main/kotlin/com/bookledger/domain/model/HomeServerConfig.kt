package com.bookledger.domain.model

data class HomeServerConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val apiToken: String = "",
    val autoBackupEnabled: Boolean = false,
    val fallbackToDirectKeys: Boolean = true
) {
    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/')

    val hasValidHttpsUrl: Boolean
        get() = normalizedBaseUrl.startsWith("https://", ignoreCase = true) &&
            normalizedBaseUrl.length > "https://".length

    val isConfigured: Boolean
        get() = enabled && hasValidHttpsUrl && apiToken.trim().isNotEmpty()
}
