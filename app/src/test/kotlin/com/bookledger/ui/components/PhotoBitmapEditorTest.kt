package com.bookledger.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoBitmapEditorTest {

    private fun makeTestJpeg(width: Int = 200, height: Int = 100): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun rotates90DegreesAndSwapsDimensions() {
        val raw = makeTestJpeg(width = 200, height = 100)
        val edited = PhotoBitmapEditor.applyEdits(
            rawBytes = raw,
            rotationDegrees = 90,
            cropRect = NormalizedCropRect(),
            strokes = emptyList()
        )
        assertNotNull(edited)
        val decoded = BitmapFactory.decodeByteArray(edited!!, 0, edited.size)
        assertEquals(100, decoded.width)
        assertEquals(200, decoded.height)
    }

    @Test
    fun cropsAndAppliesHighlighterStrokes() {
        val raw = makeTestJpeg(width = 200, height = 200)
        val edited = PhotoBitmapEditor.applyEdits(
            rawBytes = raw,
            rotationDegrees = 0,
            cropRect = NormalizedCropRect(0.25f, 0.25f, 0.75f, 0.75f),
            strokes = listOf(
                HighlightStroke(
                    colorArgb = Color.YELLOW,
                    widthFraction = 0.04f,
                    points = listOf(0.2f to 0.5f, 0.8f to 0.5f)
                )
            )
        )
        assertNotNull(edited)
        val decoded = BitmapFactory.decodeByteArray(edited!!, 0, edited.size)
        assertEquals(100, decoded.width)
        assertEquals(100, decoded.height)
    }
}
