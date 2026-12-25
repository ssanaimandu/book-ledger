package com.bookledger.data.remote.nl

import com.bookledger.data.remote.HtmlEntityDecoder
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import kotlinx.serialization.json.Json

object NationalLibraryParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val numberRegex = Regex("(\\d+)")
    private val kdcPrefixRegex = Regex("^(\\d)\\d*.*$")

    private val kdcMap = mapOf(
        "0" to "총류",
        "1" to "철학",
        "2" to "종교",
        "3" to "사회과학",
        "4" to "자연과학",
        "5" to "기술과학",
        "6" to "예술",
        "7" to "언어",
        "8" to "문학",
        "9" to "역사"
    )

    fun parseFirstItem(rawJson: String): BookMetadata? = parseItems(rawJson).firstOrNull()

    fun parseItems(rawJson: String): List<BookMetadata> {
        val response = json.decodeFromString(NationalLibraryResponse.serializer(), rawJson)
        if (response.result.equals("ERROR", ignoreCase = true) || !response.errCode.isNullOrBlank()) {
            throw IllegalStateException(
                "국립중앙도서관 API 오류 (${response.errCode.orEmpty()}): ${response.errMessage.orEmpty()}"
            )
        }
        return response.docs.map { it.toBookMetadata() }
    }

    private fun NationalLibraryDocDto.toBookMetadata(): BookMetadata {
        val rawCat = subject?.trim()?.takeIf { it.isNotEmpty() }
        val (l1, l2) = mapSubject(rawCat)
        val rawDate = publishPredate?.takeIf { it.isNotBlank() } ?: publishDate
        val pubYear = rawDate?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1000..9999 }

        return BookMetadata(
            isbn13 = eaIsbn?.replace("-", "")?.trim()?.takeIf { it.isNotEmpty() },
            title = HtmlEntityDecoder.decode(title).trim(),
            author = HtmlEntityDecoder.decode(author).trim(),
            publisher = publisher?.let(HtmlEntityDecoder::decode)?.trim()?.takeIf { it.isNotEmpty() },
            pubYear = pubYear,
            rawCategory = rawCat,
            categoryL1 = l1,
            categoryL2 = l2,
            totalPages = parsePageCount(page),
            coverUrl = null,
            primaryLinkUrl = null,
            primaryLinkLabel = null,
            source = BookSource.NATIONAL_LIBRARY
        )
    }

    fun parsePageCount(rawPage: String?): Int {
        if (rawPage.isNullOrBlank()) return 0
        // Trim physical dimension/illustration details after ';' or ':'
        val mainPart = rawPage.substringBefore(';').substringBefore(':').trim()
        val matches = numberRegex.findAll(mainPart).mapNotNull { it.value.toIntOrNull() }.toList()
        return matches.lastOrNull()?.takeIf { it > 0 } ?: 0
    }

    fun mapSubject(rawSubject: String?): Pair<String, String?> {
        val value = rawSubject?.trim()?.takeIf { it.isNotEmpty() } ?: return "미분류" to null
        val kdcMatch = kdcPrefixRegex.matchEntire(value)
        if (kdcMatch != null) {
            val digit = kdcMatch.groupValues[1]
            return (kdcMap[digit] ?: "미분류") to null
        }
        if (value.contains('>')) {
            val parts = value.split('>').map { it.trim() }.filter { it.isNotEmpty() }
            val l1 = parts.getOrNull(0) ?: "미분류"
            val l2 = parts.getOrNull(1)
            return l1 to l2
        }
        return value to null
    }
}
