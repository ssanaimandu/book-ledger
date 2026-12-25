package com.bookledger.domain.logic

data class TextLineObservation(
    val text: String,
    val centerYRatio: Float,
    val heightRatio: Float
)

object PageNumberExtractor {

    private val standalonePageRegex = Regex("^[-–—·•\\s]*(?:p\\.?\\s*)?(\\d{1,4})(?:\\s*쪽|\\s*p\\.?)?[-–—·•\\s]*$", RegexOption.IGNORE_CASE)
    private val anyNumberRegex = Regex("\\b(\\d{1,4})\\b")

    fun extractCandidates(
        lines: List<TextLineObservation>,
        currentPage: Int = 0,
        totalPages: Int = 0,
        maxResults: Int = 5
    ): List<Int> {
        val scores = mutableMapOf<Int, Int>()

        for (line in lines) {
            val trimmed = line.text.trim()
            if (trimmed.isEmpty()) continue

            val isHeaderOrFooter = line.centerYRatio <= 0.22f || line.centerYRatio >= 0.78f
            val standaloneMatch = standalonePageRegex.matchEntire(trimmed)

            if (standaloneMatch != null) {
                val number = standaloneMatch.groupValues[1].toIntOrNull() ?: continue
                if (number !in 1..5000) continue
                var score = 50
                if (isHeaderOrFooter) score += 40
                score += contextScore(number, currentPage, totalPages)
                scores[number] = maxOf(scores[number] ?: Int.MIN_VALUE, score)
            } else {
                for (match in anyNumberRegex.findAll(trimmed)) {
                    val number = match.groupValues[1].toIntOrNull() ?: continue
                    if (number !in 1..5000) continue
                    var score = 10
                    if (isHeaderOrFooter) score += 15
                    score += contextScore(number, currentPage, totalPages)
                    scores[number] = maxOf(scores[number] ?: Int.MIN_VALUE, score)
                }
            }
        }

        return scores.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
            .take(maxResults)
    }

    private fun contextScore(number: Int, currentPage: Int, totalPages: Int): Int {
        var score = 0
        if (totalPages > 0) {
            score += if (number <= totalPages) 25 else -40
        }
        if (currentPage > 0) {
            score += if (number > currentPage) 20 else -15
        }
        if (number in 1900..2100 && (totalPages == 0 || number > totalPages)) {
            score -= 30
        }
        return score
    }
}
