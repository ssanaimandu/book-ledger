package com.bookledger.data.remote.cover

import io.ktor.client.HttpClient
import io.ktor.client.request.head
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess

interface CoverResolver {
    suspend fun resolveCoverUrl(isbn13: String): String?
}

/**
 * Keyless ISBN-13 cover resolver.
 * Priority: Kyobo Book Centre CDN -> Open Library Covers.
 */
class IsbnCoverResolver(
    private val httpClient: HttpClient
) : CoverResolver {

    override suspend fun resolveCoverUrl(isbn13: String): String? {
        val cleaned = isbn13.replace("-", "").trim()
        if (cleaned.length != 13 || !cleaned.all { it.isDigit() }) return null

        val candidates = listOf(
            kyoboCoverUrl(cleaned),
            openLibraryCoverUrl(cleaned)
        )
        for (url in candidates) {
            if (isReachableImage(url)) return url
        }
        return null
    }

    private suspend fun isReachableImage(url: String): Boolean = runCatching {
        val response = httpClient.head(url)
        response.status.isSuccess() &&
            response.contentType()?.match(ContentType.Image.Any) == true
    }.getOrDefault(false)

    companion object {
        fun kyoboCoverUrl(isbn13: String): String =
            "https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/$isbn13.jpg"

        fun openLibraryCoverUrl(isbn13: String): String =
            "https://covers.openlibrary.org/b/isbn/$isbn13-L.jpg?default=false"
    }
}
