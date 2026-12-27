package com.bookledger.ui.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import com.bookledger.domain.logic.IsbnNormalizer
import com.bookledger.domain.logic.IsbnTextExtractor
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

object ImageResizeUtil {
    private const val MAX_DIMENSION_PX = 896
    private const val JPEG_QUALITY = 75

    suspend fun loadAndCompressJpeg(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext null
            compressJpegBytes(rawBytes)
        }.getOrNull()
    }

    suspend fun compressBitmapToJpeg(bitmap: Bitmap, rotationDegrees: Int = 0): ByteArray = withContext(Dispatchers.IO) {
        val rotated = if (rotationDegrees != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else {
            bitmap
        }
        val scaled = scaleDownIfNeeded(rotated, MAX_DIMENSION_PX)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== rotated) scaled.recycle()
        if (rotated !== bitmap) rotated.recycle()
        out.toByteArray()
    }

    fun compressJpegBytes(rawBytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_DIMENSION_PX * 2 ||
            bounds.outHeight / sampleSize > MAX_DIMENSION_PX * 2
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
            ?: throw IllegalStateException("이미지를 디코딩할 수 없습니다.")
        val scaled = scaleDownIfNeeded(decoded, MAX_DIMENSION_PX)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== decoded) {
            scaled.recycle()
        }
        decoded.recycle()
        return out.toByteArray()
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    /**
     * Checks a still photo for a valid ISBN-13 barcode or printed ISBN-10/13 number locally
     * before invoking any LLM.
     */
    suspend fun detectIsbnInJpeg(jpegBytes: ByteArray): String? = withContext(Dispatchers.Default) {
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return@withContext null
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13)
            .build()
        val scanner = BarcodeScanning.getClient(options)
        val textRecognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        try {
            val input = InputImage.fromBitmap(bitmap, 0)
            val fromBarcode = suspendCancellableCoroutine<String?> { cont ->
                scanner.process(input)
                    .addOnSuccessListener { barcodes ->
                        val isbn = barcodes.firstNotNullOfOrNull { barcode ->
                            val raw = barcode.rawValue ?: return@firstNotNullOfOrNull null
                            IsbnNormalizer.normalizeToIsbn13(raw)
                        }
                        if (cont.isActive) cont.resume(isbn)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
            if (fromBarcode != null) return@withContext fromBarcode

            suspendCancellableCoroutine { cont ->
                textRecognizer.process(input)
                    .addOnSuccessListener { visionText ->
                        val lines = visionText.textBlocks.flatMap { block ->
                            if (block.lines.isNotEmpty()) block.lines.map { it.text } else listOf(block.text)
                        }
                        val printed = IsbnTextExtractor.extractFromBlocks(lines)
                        if (cont.isActive) cont.resume(printed)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        } finally {
            scanner.close()
            textRecognizer.close()
            bitmap.recycle()
        }
    }
}
