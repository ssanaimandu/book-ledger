package com.bookledger.domain.model

enum class CoverRecognitionEngine(val displayName: String) {
    GEMINI("Google AI Studio (Gemini)"),
    OPENROUTER("OpenRouter"),
    ON_DEVICE_OCR("온디바이스 ML (OCR)")
}

data class ApiKeysConfig(
    val nlApiKey: String = "",
    val geminiApiKey: String = "",
    val openRouterApiKey: String = ""
)

object RecognitionSettingsHelper {
    val DEFAULT_ENGINE_ORDER = listOf(
        CoverRecognitionEngine.GEMINI,
        CoverRecognitionEngine.OPENROUTER,
        CoverRecognitionEngine.ON_DEVICE_OCR
    )

    val DEFAULT_GEMINI_MODELS = listOf(
        "gemini-flash-latest",
        "gemini-flash-lite-latest",
        "gemma-4-26b-a4b-it",
        "gemma-4-31b-it"
    )

    val DEFAULT_OPENROUTER_MODELS = listOf(
        "google/gemma-4-26b-a4b-it:free",
        "google/gemma-4-31b-it:free",
        "openrouter/free"
    )

    fun encodeEngineOrder(order: List<CoverRecognitionEngine>): String =
        order.distinct().joinToString(",") { it.name }

    fun decodeEngineOrder(raw: String?): List<CoverRecognitionEngine> {
        if (raw.isNullOrBlank()) return DEFAULT_ENGINE_ORDER
        val parsed = raw.split(",")
            .mapNotNull { token ->
                runCatching { CoverRecognitionEngine.valueOf(token.trim()) }.getOrNull()
            }
            .distinct()
        val missing = DEFAULT_ENGINE_ORDER.filter { it !in parsed }
        return parsed + missing
    }

    fun encodeModelList(models: List<String>): String =
        models.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")

    fun decodeModelList(raw: String?, defaults: List<String>): List<String> {
        if (raw.isNullOrBlank()) return defaults
        val parsed = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return parsed.ifEmpty { defaults }
    }

    fun <T> moveItem(list: List<T>, index: Int, delta: Int): List<T> {
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        return mutable
    }
}
