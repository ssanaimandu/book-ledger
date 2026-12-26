package com.bookledger.data.local.file

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

class CoverImageManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val coversDir: File
        get() = File(context.filesDir, COVERS_FOLDER).apply { if (!exists()) mkdirs() }

    suspend fun cacheCover(bookUuid: String, coverUrl: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(coverUrl).build()
            val bytes = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body.bytes()
            }
            saveCoverFromBytes(bookUuid, bytes)
        }.getOrNull()
    }

    suspend fun saveCoverFromBytes(bookUuid: String, rawBytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching {
            val original = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@withContext null
            val scaled = scaleDownIfNeeded(original, MAX_WIDTH_PX)
            val relativePath = "$COVERS_FOLDER/$bookUuid.webp"
            val outputFile = File(context.filesDir, relativePath)
            outputFile.parentFile?.mkdirs()

            val compressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(outputFile).use { stream ->
                scaled.compress(compressFormat, WEBP_QUALITY, stream)
            }
            if (scaled !== original) scaled.recycle()
            original.recycle()
            relativePath
        }.getOrNull()
    }

    suspend fun saveNotePhotoFromBytes(noteUuid: String, rawBytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching {
            val original = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@withContext null
            val scaled = scaleDownIfNeeded(original, MAX_NOTE_WIDTH_PX)
            val relativePath = "$COVERS_FOLDER/note_$noteUuid.webp"
            val outputFile = File(context.filesDir, relativePath)
            outputFile.parentFile?.mkdirs()

            val compressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(outputFile).use { stream ->
                scaled.compress(compressFormat, NOTE_WEBP_QUALITY, stream)
            }
            if (scaled !== original) scaled.recycle()
            original.recycle()
            relativePath
        }.getOrNull()
    }

    fun resolveCoverFile(relativePath: String?): File? {
        if (relativePath.isNullOrBlank()) return null
        val file = File(context.filesDir, relativePath)
        return file.takeIf { it.exists() && it.isFile }
    }

    fun deleteCover(relativePath: String?) {
        if (relativePath.isNullOrBlank()) return
        runCatching { File(context.filesDir, relativePath).delete() }
    }

    fun clearAllCovers() {
        runCatching { coversDir.deleteRecursively() }
    }

    fun listCoverFiles(): List<File> =
        coversDir.listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedBy { it.name }
            .orEmpty()

    fun writeCoverFile(fileName: String, bytes: ByteArray): String? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        return runCatching {
            val relativePath = "$COVERS_FOLDER/$fileName"
            val outputFile = File(context.filesDir, relativePath)
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(bytes)
            relativePath
        }.getOrNull()
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val ratio = maxWidth.toFloat() / bitmap.width.toFloat()
        val targetHeight = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, targetHeight, true)
    }

    private companion object {
        const val COVERS_FOLDER = "covers"
        const val MAX_WIDTH_PX = 600
        const val WEBP_QUALITY = 80
        const val MAX_NOTE_WIDTH_PX = 1280
        const val NOTE_WEBP_QUALITY = 82
    }
}
