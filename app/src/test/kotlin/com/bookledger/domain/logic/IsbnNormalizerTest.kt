package com.bookledger.domain.logic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IsbnNormalizerTest {

    @Test
    fun `valid 978 and 979 ISBN-13 pass validation`() {
        assertTrue(IsbnNormalizer.isValidIsbn13("9788966260959"))
        assertTrue(IsbnNormalizer.isValidIsbn13("978-89-6626-095-9"))
        assertTrue(IsbnNormalizer.isValidIsbn13("9791162245620"))
    }

    @Test
    fun `invalid check digit fails validation`() {
        assertFalse(IsbnNormalizer.isValidIsbn13("9788966260958"))
    }

    @Test
    fun `non-book 880 barcode and EAN-5 add-on are rejected`() {
        // 8801234567893 is a valid EAN-13 Korean retail barcode, not an ISBN
        assertFalse(IsbnNormalizer.isValidIsbn13("8801234567893"))
        assertFalse(IsbnNormalizer.isValidIsbn13("03810"))
        assertFalse(IsbnNormalizer.isValidIsbn13("978896626095"))
        assertFalse(IsbnNormalizer.isValidIsbn13(""))
    }

    @Test
    fun `normalizeToIsbn13 converts valid ISBN-10 including X check digit`() {
        assertEquals("9780306406157", IsbnNormalizer.normalizeToIsbn13("0-306-40615-2"))
        assertEquals("9780804429573", IsbnNormalizer.normalizeToIsbn13("080442957X"))
        assertEquals("9780804429573", IsbnNormalizer.normalizeToIsbn13("080442957x"))
    }

    @Test
    fun `normalizeToIsbn13 strips hyphens for ISBN-13 and rejects invalid input`() {
        assertEquals("9788966260959", IsbnNormalizer.normalizeToIsbn13("978-89-6626-095-9"))
        assertNull(IsbnNormalizer.normalizeToIsbn13("0-306-40615-9"))
        assertNull(IsbnNormalizer.normalizeToIsbn13("8801234567893"))
        assertNull(IsbnNormalizer.normalizeToIsbn13("not-an-isbn"))
        assertNull(IsbnNormalizer.normalizeToIsbn13(null))
    }
}
