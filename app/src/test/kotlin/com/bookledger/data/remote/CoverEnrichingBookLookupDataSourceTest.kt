package com.bookledger.data.remote

import com.bookledger.data.remote.cover.CoverResolver
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.BookMetadata
import com.bookledger.domain.model.BookSource
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CoverEnrichingBookLookupDataSourceTest {

    private val baseMeta = BookMetadata(
        isbn13 = "9788966260959",
        title = "클린 코드",
        author = "로버트 C. 마틴",
        totalPages = 584,
        categoryL1 = "기술과학",
        coverUrl = null,
        source = BookSource.NATIONAL_LIBRARY
    )

    @Test
    fun `enriches coverUrl via CoverResolver when metadata lacks cover`() = runTest {
        val source = CoverEnrichingBookLookupDataSource(
            primary = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String) = Result.success(baseMeta)
            },
            coverResolver = object : CoverResolver {
                override suspend fun resolveCoverUrl(isbn13: String) =
                    "https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/$isbn13.jpg"
            }
        )

        val result = source.findByIsbn("9788966260959").getOrThrow()!!
        assertEquals("https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/9788966260959.jpg", result.coverUrl)
        assertEquals(584, result.totalPages)
    }

    @Test
    fun `returns metadata cleanly when cover resolution returns null`() = runTest {
        val source = CoverEnrichingBookLookupDataSource(
            primary = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String) = Result.success(baseMeta)
            },
            coverResolver = object : CoverResolver {
                override suspend fun resolveCoverUrl(isbn13: String): String? = null
            }
        )

        val result = source.findByIsbn("9788966260959")
        assertTrue(result.isSuccess)
        assertNull(result.getOrNull()?.coverUrl)
    }

    @Test
    fun `forwards searchByQuery directly to primary`() = runTest {
        val source = CoverEnrichingBookLookupDataSource(
            primary = object : BookLookupDataSource {
                override suspend fun findByIsbn(isbn13: String) = Result.success(null)
                override suspend fun searchByQuery(title: String, author: String?, limit: Int) =
                    Result.success(listOf(baseMeta))
            },
            coverResolver = object : CoverResolver {
                override suspend fun resolveCoverUrl(isbn13: String): String? = null
            }
        )
        assertEquals(listOf(baseMeta), source.searchByQuery("클린 코드", "마틴").getOrThrow())
    }
}
