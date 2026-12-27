package com.bookledger.domain.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IsbnTextExtractorTest {

    @Test
    fun extractsIsbn13WithKeywordHyphensAndKoreanAddonCode() {
        val text = "ISBN 978-89-6626-095-9 03000"
        assertEquals("9788966260959", IsbnTextExtractor.extractFirstIsbn13(text))
    }

    @Test
    fun extractsIsbn13WithoutKeyword() {
        val text = "값 18,000원\n978-89-374-1756-6"
        assertEquals("9788937417566", IsbnTextExtractor.extractFirstIsbn13(text))
    }

    @Test
    fun convertsLegacyIsbn10ToIsbn13() {
        // 89-6626-095-0 -> 9788966260959
        val text = "ISBN 89-6626-095-0"
        assertEquals("9788966260959", IsbnTextExtractor.extractFirstIsbn13(text))
    }

    @Test
    fun correctsCommonOcrSubstitutionsAndValidatesChecksum() {
        // O -> 0, l -> 1, S -> 5
        val text = "ISBN 978-89-6626-O9S-9"
        assertEquals("9788966260959", IsbnTextExtractor.extractFirstIsbn13(text))
    }

    @Test
    fun extractsAcrossMultipleOcrBlocks() {
        val blocks = listOf("민음사 세계문학전집", "ISBN", "978-89-374-1756-6")
        assertEquals("9788937417566", IsbnTextExtractor.extractFromBlocks(blocks))
    }

    @Test
    fun rejectsInvalidChecksumAndNonIsbnNumbers() {
        assertNull(IsbnTextExtractor.extractFirstIsbn13("ISBN 978-89-6626-095-0"))
        assertNull(IsbnTextExtractor.extractFirstIsbn13("전화 010-1234-5678 정가 15,000원 2026122700"))
        assertNull(IsbnTextExtractor.extractFirstIsbn13(""))
    }
}
