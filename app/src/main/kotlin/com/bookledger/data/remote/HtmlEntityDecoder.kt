package com.bookledger.data.remote

object HtmlEntityDecoder {
    private val numericEntityRegex = Regex("&#(x?[0-9a-fA-F]+);")
    private val htmlTagRegex = Regex("<[^>]+>")

    fun stripTagsAndDecode(input: String): String =
        decode(htmlTagRegex.replace(input, ""))

    fun decode(input: String): String {
        if (!input.contains('&')) return input
        val namedReplaced = input
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
        val numericReplaced = numericEntityRegex.replace(namedReplaced) { match ->
            val token = match.groupValues[1]
            val codePoint = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
        return numericReplaced.replace("&amp;", "&")
    }
}
