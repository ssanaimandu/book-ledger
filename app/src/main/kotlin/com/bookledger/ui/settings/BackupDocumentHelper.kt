package com.bookledger.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.bookledger.data.backup.BackupDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

object BackupDocumentHelper {
    private const val BACKUP_MIME_TYPE = "application/octet-stream"
    private const val MAX_RESTORE_BYTES = 100 * 1024 * 1024
    private val LOCAL_DOWNLOADS_INITIAL_URI: Uri =
        Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")

    fun createBackupDocumentIntent(
        destination: BackupDestination,
        suggestedFilename: String
    ): Intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = BACKUP_MIME_TYPE
        putExtra(Intent.EXTRA_TITLE, suggestedFilename)
        if (destination == BackupDestination.LOCAL) {
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, LOCAL_DOWNLOADS_INITIAL_URI)
        } else {
            putExtra(Intent.EXTRA_LOCAL_ONLY, false)
        }
    }

    fun openBackupDocumentIntent(destination: BackupDestination): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (destination == BackupDestination.LOCAL) {
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, LOCAL_DOWNLOADS_INITIAL_URI)
            } else {
                putExtra(Intent.EXTRA_LOCAL_ONLY, false)
            }
        }

    suspend fun writeBytesToUri(
        context: Context,
        uri: Uri,
        bytes: ByteArray
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IllegalStateException("선택한 위치에 백업 파일을 쓸 수 없습니다.")
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
        }
    }

    suspend fun readBytesFromUri(
        context: Context,
        uri: Uri
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("선택한 백업 파일을 읽을 수 없습니다.")
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RESTORE_BYTES) {
                        throw IllegalArgumentException("백업 파일 용량이 허용 한도(100MB)를 초과했습니다.")
                    }
                    out.write(buffer, 0, read)
                }
                if (total == 0) {
                    throw IllegalArgumentException("선택한 백업 파일이 비어 있습니다.")
                }
                out.toByteArray()
            }
        }
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "bookledger_backup.blbak"
    }
}
