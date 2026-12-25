package com.bookledger.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import com.bookledger.domain.logic.PageNumberExtractor
import com.bookledger.domain.logic.TextLineObservation
import com.bookledger.ui.scanner.ImageResizeUtil
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

data class TempCaptureFile(
    val file: File,
    val uri: Uri
)

object PageNumberOcr {

    fun createTempCaptureFile(context: Context): TempCaptureFile {
        val dir = File(context.cacheDir, "page_captures").apply { if (!exists()) mkdirs() }
        val file = File.createTempFile("page_", ".jpg", dir)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return TempCaptureFile(file = file, uri = uri)
    }

    suspend fun recognizePageNumbers(
        context: Context,
        capture: TempCaptureFile,
        currentPage: Int = 0,
        totalPages: Int = 0
    ): List<Int> = withContext(Dispatchers.Default) {
        try {
            val jpegBytes = ImageResizeUtil.loadAndCompressJpeg(context, capture.uri)
                ?: return@withContext emptyList()
            val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return@withContext emptyList()
            val imgHeight = bitmap.height.coerceAtLeast(1).toFloat()
            val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            try {
                val input = InputImage.fromBitmap(bitmap, 0)
                val observations = suspendCancellableCoroutine<List<TextLineObservation>> { cont ->
                    recognizer.process(input)
                        .addOnSuccessListener { visionText ->
                            val lines = visionText.textBlocks.flatMap { block ->
                                if (block.lines.isNotEmpty()) {
                                    block.lines.map { line ->
                                        val box = line.boundingBox
                                        TextLineObservation(
                                            text = line.text,
                                            centerYRatio = if (box != null) box.centerY() / imgHeight else 0.5f,
                                            heightRatio = if (box != null) box.height() / imgHeight else 0f
                                        )
                                    }
                                } else {
                                    val box = block.boundingBox
                                    listOf(
                                        TextLineObservation(
                                            text = block.text,
                                            centerYRatio = if (box != null) box.centerY() / imgHeight else 0.5f,
                                            heightRatio = if (box != null) box.height() / imgHeight else 0f
                                        )
                                    )
                                }
                            }
                            if (cont.isActive) cont.resume(lines)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(emptyList())
                        }
                }
                PageNumberExtractor.extractCandidates(
                    lines = observations,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    maxResults = 5
                )
            } finally {
                recognizer.close()
                bitmap.recycle()
            }
        } finally {
            runCatching { capture.file.delete() }
        }
    }
}
