package com.bookledger.data.remote.homeserver

import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.HomeServerConfig

class HomeServerFirstBookLookupDataSource(
    private val homeServerClient: HomeServerClient,
    private val fallback: BookLookupDataSource,
    private val circuitBreaker: HomeServerCircuitBreaker,
    private val configProvider: suspend () -> HomeServerConfig
) : BookLookupDataSource {

    override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
        val cfg = configProvider()
        if (!cfg.isConfigured || !circuitBreaker.allowRequest()) {
            return fallback.findByIsbn(isbn13)
        }

        val remote = homeServerClient.findByIsbn(isbn13)
        if (remote.isSuccess) {
            circuitBreaker.recordSuccess()
            return remote
        }

        val error = remote.exceptionOrNull()!!
        circuitBreaker.recordThrowable(error)
        return if (cfg.fallbackToDirectKeys) {
            fallback.findByIsbn(isbn13)
        } else {
            remote
        }
    }

    override suspend fun searchByQuery(
        title: String,
        author: String?,
        limit: Int
    ): Result<List<BookMetadata>> {
        val cfg = configProvider()
        if (!cfg.isConfigured || !circuitBreaker.allowRequest()) {
            return fallback.searchByQuery(title, author, limit)
        }

        val remote = homeServerClient.searchByQuery(title, author, limit)
        if (remote.isSuccess) {
            circuitBreaker.recordSuccess()
            return remote
        }

        val error = remote.exceptionOrNull()!!
        circuitBreaker.recordThrowable(error)
        return if (cfg.fallbackToDirectKeys) {
            fallback.searchByQuery(title, author, limit)
        } else {
            remote
        }
    }
}
