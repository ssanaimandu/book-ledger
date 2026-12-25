package com.bookledger.data.remote.nl

import com.bookledger.domain.model.BookSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class NationalLibraryParserTest {

    @Test
    fun `parses valid Seoji JSON with numeric KDC subject and page count`() {
        val json = """
            {
              "TOTAL_COUNT": "1",
              "PAGE_NO": "1",
              "docs": [
                {
                  "TITLE": "클린 코드 &amp; 아키텍처",
                  "AUTHOR": "홍길동 지음",
                  "PUBLISHER": "인사이트",
                  "PUBLISH_PREDATE": "20240515",
                  "EA_ISBN": "9788966260959",
                  "PAGE": "xii, 432 p. ; 23 cm",
                  "SUBJECT": "005"
                }
              ]
            }
        """.trimIndent()

        val result = NationalLibraryParser.parseFirstItem(json)
        assertNotNull(result)
        result!!
        assertEquals("9788966260959", result.isbn13)
        assertEquals("클린 코드 & 아키텍처", result.title)
        assertEquals("홍길동 지음", result.author)
        assertEquals("인사이트", result.publisher)
        assertEquals(2024, result.pubYear)
        assertEquals(432, result.totalPages)
        assertEquals("총류", result.categoryL1)
        assertNull(result.coverUrl)
        assertNull(result.primaryLinkUrl)
        assertEquals(BookSource.NATIONAL_LIBRARY, result.source)
    }

    @Test
    fun `maps all KDC top digits and hierarchical string subjects`() {
        assertEquals("문학", NationalLibraryParser.mapSubject("8").first)
        assertEquals("기술과학", NationalLibraryParser.mapSubject("5").first)
        assertEquals("자연과학", NationalLibraryParser.mapSubject("400").first)
        assertEquals("컴퓨터공학" to "인공지능", NationalLibraryParser.mapSubject("컴퓨터공학 > 인공지능 > 일반"))
        assertEquals("미분류" to null, NationalLibraryParser.mapSubject(""))
        assertEquals("미분류" to null, NationalLibraryParser.mapSubject(null))
    }

    @Test
    fun `extracts page number from various NL PAGE formats`() {
        assertEquals(348, NationalLibraryParser.parsePageCount("348"))
        assertEquals(312, NationalLibraryParser.parsePageCount("312 p."))
        assertEquals(254, NationalLibraryParser.parsePageCount("254쪽"))
        assertEquals(432, NationalLibraryParser.parsePageCount("xii, 432 p. ; 23 cm"))
        assertEquals(180, NationalLibraryParser.parsePageCount("180쪽 : 삽화 ; 21cm"))
        assertEquals(0, NationalLibraryParser.parsePageCount(""))
        assertEquals(0, NationalLibraryParser.parsePageCount("미상"))
        assertEquals(0, NationalLibraryParser.parsePageCount(null))
    }

    @Test
    fun `throws when HTTP 200 body carries RESULT ERROR`() {
        val json = """{"RESULT":"ERROR","ERR_CODE":"010","ERR_MESSAGE":"인증키 정보가 없습니다."}"""
        val ex = assertThrows(IllegalStateException::class.java) {
            NationalLibraryParser.parseFirstItem(json)
        }
        assertEquals(true, ex.message?.contains("010"))
    }

    @Test
    fun `returns null when docs array is empty`() {
        assertNull(NationalLibraryParser.parseFirstItem("""{"TOTAL_COUNT":"0","docs":[]}"""))
    }

    @Test
    fun `parseItems returns multiple parsed docs`() {
        val json = """
            {
              "TOTAL_COUNT": "2",
              "docs": [
                {
                  "TITLE": "토지 1",
                  "AUTHOR": "박경리",
                  "EA_ISBN": "9788960532403",
                  "PAGE": "392쪽",
                  "SUBJECT": "813"
                },
                {
                  "TITLE": "토지 2",
                  "AUTHOR": "박경리",
                  "EA_ISBN": "9788960532410",
                  "PAGE": "410쪽",
                  "SUBJECT": "813"
                }
              ]
            }
        """.trimIndent()
        val items = NationalLibraryParser.parseItems(json)
        assertEquals(2, items.size)
        assertEquals("토지 1", items[0].title)
        assertEquals(410, items[1].totalPages)
    }
}
