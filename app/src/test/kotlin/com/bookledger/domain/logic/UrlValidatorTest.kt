package com.bookledger.domain.logic

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UrlValidatorTest {

    @Test
    fun `accepts valid http and https urls`() {
        assertTrue(UrlValidator.isValidWebUrl("https://www.aladin.co.kr/shop/wproduct.aspx?ItemId=123"))
        assertTrue(UrlValidator.isValidWebUrl("http://example.com/book"))
    }

    @Test
    fun `rejects unsafe or malformed urls`() {
        assertFalse(UrlValidator.isValidWebUrl("javascript:alert(1)"))
        assertFalse(UrlValidator.isValidWebUrl("file:///etc/passwd"))
        assertFalse(UrlValidator.isValidWebUrl("content://media/external"))
        assertFalse(UrlValidator.isValidWebUrl("https://"))
        assertFalse(UrlValidator.isValidWebUrl(""))
        assertFalse(UrlValidator.isValidWebUrl("www.aladin.co.kr"))
    }

    @Test
    fun `normalizeToHttps upgrades http scheme only`() {
        assertEquals(
            "https://image.aladin.co.kr/product/cover.jpg",
            UrlValidator.normalizeToHttps("http://image.aladin.co.kr/product/cover.jpg")
        )
        assertEquals(
            "https://image.aladin.co.kr/product/cover.jpg",
            UrlValidator.normalizeToHttps("https://image.aladin.co.kr/product/cover.jpg")
        )
        assertEquals(
            "https://image.aladin.co.kr/product/cover.jpg",
            UrlValidator.normalizeToHttps("HTTP://image.aladin.co.kr/product/cover.jpg")
        )
    }
}
