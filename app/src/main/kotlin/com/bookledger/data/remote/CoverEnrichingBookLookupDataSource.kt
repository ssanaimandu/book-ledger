package com.bookledger.data.remote

import com.bookledger.data.remote.cover.CoverResolver
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata

/**
 * Primary: National Library ISBN Seoji API.
 * Cover enrichment: Keyless ISBN cover CDN (Kyobo -> Open Library).
 */
class CoverEnrichingBookLookupDataSource(
    private val primary: BookLookupDataSource,
    private val coverResolver: CoverResolver
) : BookLookupDataSource {

    override suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> {
        val result = primary.findByIsbn(isbn13)
        val metadata = result.getOrNull() ?: return result
        if (!metadata.coverUrl.isNullOrBlank()) return result

        val lookupIsbn = metadata.isbn13?.takeIf { it.isNotBlank() } ?: isbn13
        val resolvedCover = coverResolver.resolveCoverUrl(lookupIsbn)
        return Result.success(
            if (resolvedCover != null) metadata.copy(coverUrl = resolvedCover) else metadata
        )
    }

    override suspend fun searchByQuery(
        title: String,
        author: String?,
        limit: Int
    ): Result<List<BookMetadata>> = primary.searchByQuery(title, author, limit)
}
