package com.bookledger.data.remote.nl

import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess

class NationalLibraryBookLookupDataSource(
    private val httpClient: HttpClient,
    private val apiKeyProvider: suspend () -> String
) : BookLookupDataSource {

    override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return Result.failure(IllegalStateException("국립중앙도서관 API 키(NL_API_KEY)가 설정되지 않았습니다."))
        }
        return runCatching {
            val response = httpClient.get(ENDPOINT_URL) {
                parameter("cert_key", apiKey)
                parameter("result_style", "json")
                parameter("page_no", 1)
                parameter("page_size", 1)
                parameter("isbn", isbn13)
            }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("국립중앙도서관 API 오류 (HTTP ${response.status.value})")
            }
            NationalLibraryParser.parseFirstItem(response.bodyAsText())
        }
    }

    override suspend fun searchByQuery(
        title: String,
        author: String?,
        limit: Int
    ): Result<List<BookMetadata>> {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return Result.failure(IllegalStateException("국립중앙도서관 API 키(NL_API_KEY)가 설정되지 않았습니다."))
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return Result.success(emptyList())
        val cleanAuthor = author?.trim()?.takeIf { it.isNotEmpty() }

        return runCatching {
            val firstTry = fetchByQuery(apiKey, cleanTitle, cleanAuthor, limit)
            if (firstTry.isNotEmpty() || cleanAuthor == null) {
                firstTry
            } else {
                // Retry with title only when combined title+author yields no matches
                fetchByQuery(apiKey, cleanTitle, null, limit)
            }
        }
    }

    private suspend fun fetchByQuery(
        apiKey: String,
        title: String,
        author: String?,
        limit: Int
    ): List<BookMetadata> {
        val response = httpClient.get(ENDPOINT_URL) {
            parameter("cert_key", apiKey)
            parameter("result_style", "json")
            parameter("page_no", 1)
            parameter("page_size", limit.coerceIn(1, 20))
            parameter("title", title)
            if (!author.isNullOrBlank()) {
                parameter("author", author)
            }
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("국립중앙도서관 API 오류 (HTTP ${response.status.value})")
        }
        return NationalLibraryParser.parseItems(response.bodyAsText())
    }

    companion object {
        const val ENDPOINT_URL = "https://www.nl.go.kr/seoji/SearchApi.do"
    }
}
