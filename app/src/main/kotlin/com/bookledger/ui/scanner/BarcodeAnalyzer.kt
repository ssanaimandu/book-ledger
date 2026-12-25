package com.bookledger.ui.scanner

import android.graphics.Rect
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.bookledger.domain.logic.IsbnNormalizer
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

class BarcodeAnalyzer(
    private val onIsbnCandidate: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_EAN_13)
        .build()

    private val scanner = BarcodeScanning.getClient(options)
    val isPaused = AtomicBoolean(false)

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
                if (isPaused.get()) return@addOnSuccessListener
                for (barcode in barcodes) {
                    val box = barcode.boundingBox ?: continue
                    val centerX = box.centerX()
                    val centerY = box.centerY()
                    if (!roi.contains(centerX, centerY)) continue

                    val raw = barcode.rawValue ?: continue
                    if (IsbnNormalizer.isValidIsbn13(raw)) {
                        onIsbnCandidate(IsbnNormalizer.normalizeToIsbn13(raw) ?: continue)
                        break
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    fun close() {
        scanner.close()
    }
}
