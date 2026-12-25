package com.bookledger.ui.scanner

import android.graphics.BitmapFactory
import com.bookledger.domain.lookup.OnDeviceCoverOcr
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class MlKitKoreanCoverOcr : OnDeviceCoverOcr {

    override suspend fun extractTextBlocks(jpegBytes: ByteArray): List<String> = withContext(Dispatchers.Default) {
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return@withContext emptyList()
        val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        try {
            val input = InputImage.fromBitmap(bitmap, 0)
            suspendCancellableCoroutine { cont ->
                recognizer.process(input)
                    .addOnSuccessListener { visionText ->
                        // Sort lines/blocks by bounding box height descending so large cover titles appear first
                        val items = visionText.textBlocks
                            .flatMap { block ->
                                if (block.lines.isNotEmpty()) block.lines.map { it.text to (it.boundingBox?.height() ?: 0) }
                                else listOf(block.text to (block.boundingBox?.height() ?: 0))
                            }
                            .sortedByDescending { it.second }
                            .map { (text, _) -> text.replace(Regex("\\s+"), " ").trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .take(15)
                        if (cont.isActive) cont.resume(items)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(emptyList())
                    }
            }
        } finally {
            recognizer.close()
            bitmap.recycle()
        }
    }
}
