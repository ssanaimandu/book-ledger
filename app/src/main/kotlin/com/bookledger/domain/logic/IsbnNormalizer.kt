package com.bookledger.domain.logic

object IsbnNormalizer {

    fun isValidIsbn13(raw: String?): Boolean {
        val cleaned = clean(raw) ?: return false
        if (cleaned.length != 13) return false
        if (!cleaned.startsWith("978") && !cleaned.startsWith("979")) return false
        if (!cleaned.all { it.isDigit() }) return false
        return computeEan13CheckDigit(cleaned.substring(0, 12)) == cleaned[12].digitToInt()
    }

    fun normalizeToIsbn13(raw: String?): String? {
        val cleaned = clean(raw) ?: return null
        return when (cleaned.length) {
            13 -> if (isValidIsbn13(cleaned)) cleaned else null
            10 -> convertIsbn10ToIsbn13(cleaned)
            else -> null
        }
    }

    private fun clean(raw: String?): String? {
        val value = raw?.replace("-", "")?.replace(" ", "")?.trim()?.uppercase()
        return value?.takeIf { it.isNotEmpty() }
    }

    private fun convertIsbn10ToIsbn13(isbn10: String): String? {
        val first9 = isbn10.substring(0, 9)
        if (!first9.all { it.isDigit() }) return null
        val checkChar = isbn10[9]
        val checkVal = when {
            checkChar.isDigit() -> checkChar.digitToInt()
            checkChar == 'X' -> 10
            else -> return null
        }
        val weightedSum = first9.mapIndexed { index, ch ->
            ch.digitToInt() * (10 - index)
        }.sum()
        if ((weightedSum + checkVal) % 11 != 0) return null

        val prefix12 = "978$first9"
        val eanCheck = computeEan13CheckDigit(prefix12)
        return "$prefix12$eanCheck"
    }

    private fun computeEan13CheckDigit(first12: String): Int {
        val sum = first12.mapIndexed { index, ch ->
            val weight = if (index % 2 == 0) 1 else 3
            ch.digitToInt() * weight
        }.sum()
        return (10 - (sum % 10)) % 10
    }
}
