package com.bookledger.domain.lookup

import com.bookledger.domain.model.BookMetadata

interface BookLookupDataSource {
    suspend fun findByIsbn(isbn13: String): Result<BookMetadata?>
    suspend fun searchByQuery(
        title: String,
        author: String? = null,
        limit: Int = 10
    ): Result<List<BookMetadata>> = Result.success(emptyList())
}

/**
 * Reserved for P2 cover OCR search pipeline.
 */
interface QueryRefiner {
    suspend fun refine(selectedBlocks: List<String>): String
}

class DefaultHeuristicQueryRefiner : QueryRefiner {
    override suspend fun refine(selectedBlocks: List<String>): String =
        selectedBlocks
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
