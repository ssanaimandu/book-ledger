package com.bookledger.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    fun normalized(minSize: Float = 0.08f): NormalizedCropRect {
        val l = left.coerceIn(0f, 1f - minSize)
        val t = top.coerceIn(0f, 1f - minSize)
        val r = right.coerceIn(l + minSize, 1f)
        val b = bottom.coerceIn(t + minSize, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    companion object {
        fun bookCoverPreset(imgWidth: Int, imgHeight: Int): NormalizedCropRect {
            if (imgWidth <= 0 || imgHeight <= 0) return NormalizedCropRect()
            val targetAspect = 2f / 3f
            val currentAspect = imgWidth.toFloat() / imgHeight.toFloat()
            return if (currentAspect > targetAspect) {
                val cropW = (targetAspect / currentAspect).coerceIn(0.2f, 1f)
                val padX = (1f - cropW) / 2f
                NormalizedCropRect(left = padX, top = 0f, right = 1f - padX, bottom = 1f)
            } else {
                val cropH = (currentAspect / targetAspect).coerceIn(0.2f, 1f)
                val padY = (1f - cropH) / 2f
                NormalizedCropRect(left = 0f, top = padY, right = 1f, bottom = 1f - padY)
            }
        }
    }
}

data class HighlightStroke(
    val colorArgb: Int,
    val widthFraction: Float,
    val points: List<Pair<Float, Float>>
)

object PhotoBitmapEditor {
    fun decodeAndRotate(rawBytes: ByteArray, rotationDegrees: Int): Bitmap? {
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val deg = ((rotationDegrees % 360) + 360) % 360
        if (deg == 0) return decoded
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    fun applyEdits(
        rawBytes: ByteArray,
        rotationDegrees: Int,
        cropRect: NormalizedCropRect,
        strokes: List<HighlightStroke>,
        jpegQuality: Int = 90
    ): ByteArray? {
        val base = decodeAndRotate(rawBytes, rotationDegrees) ?: return null
        val working = if (strokes.isNotEmpty()) {
            val mutable = base.copy(Bitmap.Config.ARGB_8888, true)
            if (mutable !== base) base.recycle()
            val canvas = Canvas(mutable)
            val maxDim = maxOf(mutable.width, mutable.height).toFloat()
            strokes.forEach { stroke ->
                if (stroke.points.isEmpty()) return@forEach
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = stroke.colorArgb
                    alpha = 165
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = (stroke.widthFraction * maxDim).coerceAtLeast(6f)
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                }
                if (stroke.points.size == 1) {
                    val (x, y) = stroke.points.first()
                    canvas.drawPoint(x * mutable.width, y * mutable.height, paint)
                } else {
                    val path = Path()
                    val (sx, sy) = stroke.points.first()
                    path.moveTo(sx * mutable.width, sy * mutable.height)
                    for (i in 1 until stroke.points.size) {
                        val (px, py) = stroke.points[i]
                        path.lineTo(px * mutable.width, py * mutable.height)
                    }
                    canvas.drawPath(path, paint)
                }
            }
            mutable
        } else {
            base
        }

        val c = cropRect.normalized()
        val x = (c.left * working.width).roundToInt().coerceIn(0, working.width - 1)
        val y = (c.top * working.height).roundToInt().coerceIn(0, working.height - 1)
        val w = ((c.right - c.left) * working.width).roundToInt().coerceIn(1, working.width - x)
        val h = ((c.bottom - c.top) * working.height).roundToInt().coerceIn(1, working.height - y)

        val cropped = if (x == 0 && y == 0 && w == working.width && h == working.height) {
            working
        } else {
            val out = Bitmap.createBitmap(working, x, y, w, h)
            if (out !== working) working.recycle()
            out
        }

        val baos = ByteArrayOutputStream()
        val ok = cropped.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        cropped.recycle()
        return if (ok) baos.toByteArray() else null
    }
}
