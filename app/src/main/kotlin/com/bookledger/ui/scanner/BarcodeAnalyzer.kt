package com.bookledger.ui.scanner

import android.graphics.Rect
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.bookledger.domain.logic.IsbnNormalizer
import com.bookledger.domain.logic.IsbnTextExtractor
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class BarcodeAnalyzer(
    private val onIsbnCandidate: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_EAN_13)
        .build()

    private val scanner = BarcodeScanning.getClient(options)
    private val textRecognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    val isPaused = AtomicBoolean(false)
    private val ocrInFlight = AtomicBoolean(false)
    private val lastOcrMs = AtomicLong(0L)

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isPaused.get()) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
        val rotatedWidth = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
        val rotatedHeight = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height

        // Central ROI box: 70% width x 28% height
        val roiLeft = (rotatedWidth * 0.15f).toInt()
        val roiRight = (rotatedWidth * 0.85f).toInt()
        val roiTop = (rotatedHeight * 0.36f).toInt()
        val roiBottom = (rotatedHeight * 0.64f).toInt()
        val roi = Rect(roiLeft, roiTop, roiRight, roiBottom)

        scanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                if (isPaused.get()) {
                    imageProxy.close()
                    return@addOnSuccessListener
                }
                for (barcode in barcodes) {
                    val box = barcode.boundingBox ?: continue
                    if (!roi.contains(box.centerX(), box.centerY())) continue

                    val raw = barcode.rawValue ?: continue
                    val normalized = IsbnNormalizer.normalizeToIsbn13(raw)
                    if (normalized != null) {
                        onIsbnCandidate(normalized)
                        imageProxy.close()
                        return@addOnSuccessListener
                    }
                }

                // Fallback: throttled on-device OCR for printed ISBN numbers inside central ROI
                val now = SystemClock.elapsedRealtime()
                val shouldRunOcr = (now - lastOcrMs.get()) >= OCR_INTERVAL_MS && ocrInFlight.compareAndSet(false, true)
                if (!shouldRunOcr) {
                    imageProxy.close()
                    return@addOnSuccessListener
                }
                lastOcrMs.set(now)
                textRecognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        if (isPaused.get()) return@addOnSuccessListener
                        val roiLines = visionText.textBlocks.flatMap { block ->
                            if (block.lines.isNotEmpty()) {
                                block.lines.mapNotNull { line ->
                                    val box = line.boundingBox
                                    if (box == null || roi.contains(box.centerX(), box.centerY())) line.text else null
                                }
                            } else {
                                val box = block.boundingBox
                                if (box == null || roi.contains(box.centerX(), box.centerY())) listOf(block.text) else emptyList()
                            }
                        }
                        val printedIsbn = IsbnTextExtractor.extractFromBlocks(roiLines)
                        if (printedIsbn != null) {
                            onIsbnCandidate(printedIsbn)
                        }
                    }
                    .addOnCompleteListener {
                        ocrInFlight.set(false)
                        imageProxy.close()
                    }
            }
            .addOnFailureListener {
                imageProxy.close()
            }
    }

    fun close() {
        scanner.close()
        textRecognizer.close()
    }

    companion object {
        private const val OCR_INTERVAL_MS = 450L
    }
}
