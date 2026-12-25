package com.bookledger.domain.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HomeServerQrParserTest {

    @Test
    fun parsesValidSetupQrPayload() {
        val raw = "bookledger://setup?url=https%3A%2F%2Fbookledger.tail11f7a2.ts.net&token=bl-abc123&user=wife"
        val parsed = HomeServerQrParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("https://bookledger.tail11f7a2.ts.net", parsed!!.baseUrl)
        assertEquals("bl-abc123", parsed.apiToken)
        assertEquals("wife", parsed.userId)
    }

    @Test
    fun rejectsNonHttpsOrWrongSchemeOrMissingToken() {
        assertNull(HomeServerQrParser.parse("https://example.com"))
        assertNull(HomeServerQrParser.parse("bookledger://setup?url=http%3A%2F%2Fexample.com&token=bl-123"))
        assertNull(HomeServerQrParser.parse("bookledger://setup?url=https%3A%2F%2Fexample.com&token="))
    }
}
