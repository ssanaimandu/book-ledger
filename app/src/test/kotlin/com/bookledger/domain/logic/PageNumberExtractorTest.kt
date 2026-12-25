package com.bookledger.domain.logic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageNumberExtractorTest {

    @Test
    fun `prioritizes standalone numbers at page header or footer over body numbers`() {
        val lines = listOf(
            TextLineObservation(text = "2장에서는 50가지 사례를 다룬다", centerYRatio = 0.45f, heightRatio = 0.03f),
            TextLineObservation(text = "- 142 -", centerYRatio = 0.93f, heightRatio = 0.03f),
            TextLineObservation(text = "1998", centerYRatio = 0.50f, heightRatio = 0.03f)
        )
        val candidates = PageNumberExtractor.extractCandidates(lines, currentPage = 100, totalPages = 350)
        assertEquals(142, candidates.first())
    }

    @Test
    fun `handles p_prefix and jjok suffix formats`() {
        val lines = listOf(
            TextLineObservation(text = "p. 87", centerYRatio = 0.08f, heightRatio = 0.03f),
            TextLineObservation(text = "215쪽", centerYRatio = 0.92f, heightRatio = 0.03f)
        )
        val candidates = PageNumberExtractor.extractCandidates(lines, currentPage = 80, totalPages = 300)
        assertTrue(candidates.contains(87))
        assertTrue(candidates.contains(215))
    }

    @Test
    fun `prefers numbers greater than currentPage and within totalPages`() {
        val lines = listOf(
            TextLineObservation(text = "45", centerYRatio = 0.92f, heightRatio = 0.03f),
            TextLineObservation(text = "152", centerYRatio = 0.92f, heightRatio = 0.03f),
            TextLineObservation(text = "999", centerYRatio = 0.92f, heightRatio = 0.03f)
        )
        val candidates = PageNumberExtractor.extractCandidates(lines, currentPage = 120, totalPages = 300)
        assertEquals(152, candidates.first())
    }

    @Test
    fun `deprioritizes year-like numbers when normal page number exists`() {
        val lines = listOf(
            TextLineObservation(text = "2026", centerYRatio = 0.90f, heightRatio = 0.03f),
            TextLineObservation(text = "218", centerYRatio = 0.92f, heightRatio = 0.03f)
        )
        val candidates = PageNumberExtractor.extractCandidates(lines, currentPage = 0, totalPages = 0)
        assertEquals(218, candidates.first())
    }

    @Test
    fun `returns deduplicated spread candidates capped at maxResults`() {
        val lines = listOf(
            TextLineObservation(text = "142", centerYRatio = 0.92f, heightRatio = 0.03f),
            TextLineObservation(text = "142", centerYRatio = 0.93f, heightRatio = 0.03f),
            TextLineObservation(text = "143", centerYRatio = 0.92f, heightRatio = 0.03f),
            TextLineObservation(text = "10", centerYRatio = 0.50f, heightRatio = 0.03f),
            TextLineObservation(text = "20", centerYRatio = 0.52f, heightRatio = 0.03f),
            TextLineObservation(text = "30", centerYRatio = 0.54f, heightRatio = 0.03f),
            TextLineObservation(text = "40", centerYRatio = 0.56f, heightRatio = 0.03f)
        )
        val candidates = PageNumberExtractor.extractCandidates(lines, currentPage = 100, totalPages = 300, maxResults = 5)
        assertEquals(5, candidates.size)
        assertEquals(listOf(142, 143), candidates.take(2))
    }
}
