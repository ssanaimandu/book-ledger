package com.bookledger.domain.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecognitionSettingsHelperTest {

    @Test
    fun `default engine order puts Gemini first, OpenRouter second, OnDevice OCR third`() {
        assertEquals(
            listOf(
                CoverRecognitionEngine.GEMINI,
                CoverRecognitionEngine.OPENROUTER,
                CoverRecognitionEngine.ON_DEVICE_OCR
            ),
            RecognitionSettingsHelper.DEFAULT_ENGINE_ORDER
        )
    }

    @Test
    fun `decodeEngineOrder handles valid, partial, duplicate, and corrupted values`() {
        val encoded = RecognitionSettingsHelper.encodeEngineOrder(
            listOf(
                CoverRecognitionEngine.ON_DEVICE_OCR,
                CoverRecognitionEngine.GEMINI,
                CoverRecognitionEngine.OPENROUTER
            )
        )
        assertEquals(
            listOf(
                CoverRecognitionEngine.ON_DEVICE_OCR,
                CoverRecognitionEngine.GEMINI,
                CoverRecognitionEngine.OPENROUTER
            ),
            RecognitionSettingsHelper.decodeEngineOrder(encoded)
        )

        assertEquals(
            listOf(
                CoverRecognitionEngine.OPENROUTER,
                CoverRecognitionEngine.GEMINI,
                CoverRecognitionEngine.ON_DEVICE_OCR
            ),
            RecognitionSettingsHelper.decodeEngineOrder("OPENROUTER,UNKNOWN,OPENROUTER")
        )

        assertEquals(
            RecognitionSettingsHelper.DEFAULT_ENGINE_ORDER,
            RecognitionSettingsHelper.decodeEngineOrder("")
        )
    }

    @Test
    fun `decodeModelList trims blanks, removes duplicates, and falls back to defaults when empty`() {
        val defaults = listOf("m1", "m2")
        assertEquals(defaults, RecognitionSettingsHelper.decodeModelList("", defaults))
        assertEquals(defaults, RecognitionSettingsHelper.decodeModelList("  \n  ", defaults))
        assertEquals(
            listOf("a", "b"),
            RecognitionSettingsHelper.decodeModelList(" a \n\n b \n a ", defaults)
        )
    }

    @Test
    fun `moveItemUp and moveItemDown respect list boundaries`() {
        val list = listOf("A", "B", "C")
        assertEquals(listOf("A", "B", "C"), RecognitionSettingsHelper.moveItem(list, 0, -1))
        assertEquals(listOf("B", "A", "C"), RecognitionSettingsHelper.moveItem(list, 1, -1))
        assertEquals(listOf("A", "C", "B"), RecognitionSettingsHelper.moveItem(list, 1, 1))
        assertEquals(listOf("A", "B", "C"), RecognitionSettingsHelper.moveItem(list, 2, 1))
    }
}
