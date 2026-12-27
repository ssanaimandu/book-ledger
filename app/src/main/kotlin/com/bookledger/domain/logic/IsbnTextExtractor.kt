package com.bookledger.domain.logic

/**
 * Extracts valid ISBN-13 (including ISBN-10 converted to ISBN-13) from printed OCR text.
 * Applies targeted OCR character normalization and relies on strict check-digit validation
 * via [IsbnNormalizer] to avoid false positives from prices, dates, or phone numbers.
 */
object IsbnTextExtractor {

    private val ISBN_KEYWORD_REGEX = Regex(
        pattern = """(?i)\bI[\.\s]?[S5][\.\s]?[B8][\.\s]?[NM]\b[\s:;\-]*(?:13|10)?[\s:;\-]*([0-9OoIl|SsBbZzGgXx\-\s]{10,24})"""
    )

    private val PREFIX_978_979_REGEX = Regex(
        pattern = """(?<![0-9])97[89][0-9OoIl|SsBbZzGg\-\s]{10,18}(?![0-9])"""
    )

    private val HYPHENATED_ISBN10_REGEX = Regex(
        pattern = """(?<![0-9\-])[0-9OoIl|]{1,5}-[0-9OoIl|]{1,7}-[0-9OoIl|]{1,7}-[0-9OoIl|Xx](?![0-9A-Za-z\-])"""
    )

    fun extractFirstIsbn13(text: String?): String? {
        if (text.isNullOrBlank()) return null

        // 1. Highest confidence: explicit "ISBN" keyword followed by 13 or 10 digit candidate
        for (match in ISBN_KEYWORD_REGEX.findAll(text)) {
            val rawCandidate = match.groupValues[1]
            parseCandidate(rawCandidate)?.let { return it }
        }

        // 2. High confidence: 978 / 979 prefix with valid EAN-13 check digit
        for (match in PREFIX_978_979_REGEX.findAll(text)) {
            parseCandidate(match.value)?.let { return it }
        }

        // 3. Legacy ISBN-10 only when hyphenated (avoids plain 10-digit numbers)
        for (match in HYPHENATED_ISBN10_REGEX.findAll(text)) {
            parseCandidate(match.value)?.let { return it }
        }

        return null
    }

    fun extractFromBlocks(blocks: List<String>): String? {
        if (blocks.isEmpty()) return null
        for (block in blocks) {
            extractFirstIsbn13(block)?.let { return it }
        }
        // Handle ISBN keyword on one line and digits on the next line
        return extractFirstIsbn13(blocks.joinToString("\n"))
    }

    private fun parseCandidate(raw: String): String? {
        val normalized = normalizeOcrToken(raw)
        if (normalized.length < 10) return null

        // Handle 13-digit ISBN (including trailing add-on digits like "978-89-374-1756-6 03810")
        if (normalized.length >= 13 && (normalized.startsWith("978") || normalized.startsWith("979"))) {
            for (start in 0..(normalized.length - 13)) {
                val slice13 = normalized.substring(start, start + 13)
                if (slice13.startsWith("978") || slice13.startsWith("979")) {
                    IsbnNormalizer.normalizeToIsbn13(slice13)?.let { return it }
                }
            }
            // Never slice a 978/979 candidate down to 10 digits (prevents false ISBN-10 matches)
            return null
        }

        if (normalized.length == 10) {
            return IsbnNormalizer.normalizeToIsbn13(normalized)
        }
        return null
    }

    private fun normalizeOcrToken(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '0'..'9' -> sb.append(ch)
                'O', 'o' -> sb.append('0')
                'I', 'l', '|' -> sb.append('1')
                'S', 's' -> sb.append('5')
                'B' -> sb.append('8')
                'Z', 'z' -> sb.append('2')
                'G' -> sb.append('6')
                'X', 'x' -> sb.append('X')
                '-', ' ', '\t', '\n', '\r', ':', '.' -> Unit
                else -> Unit
            }
        }
        return sb.toString()
    }
}
