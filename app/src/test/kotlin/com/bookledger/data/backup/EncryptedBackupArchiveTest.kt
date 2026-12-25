package com.bookledger.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedBackupArchiveTest {

    @Test
    fun roundTripPreservesDatabaseSettingsAndCovers() {
        val dbJson = """{"format_version":1,"db_schema_version":1,"counts":{"books":1},"data":{"books":[]}}"""
        val settings = BackupSettingsSnapshot(
            dayCutoffHour = 3,
            nlApiKey = "nl-secret",
            geminiApiKey = "gem-secret",
            openRouterApiKey = "or-secret",
            engineOrder = listOf("GEMINI", "OPENROUTER", "ON_DEVICE_OCR"),
            geminiModels = listOf("gemini-2.5-flash"),
            openRouterModels = listOf("qwen/qwen2.5-vl-32b-instruct:free"),
            homeServerEnabled = true,
            homeServerBaseUrl = "https://bookledger.tail11f7a2.ts.net",
            homeServerApiToken = "bl-token",
            homeServerAutoBackup = false,
            homeServerFallbackDirect = true
        )
        val coverBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4)

        val archive = EncryptedBackupArchive.packAndEncrypt(
            passphrase = "strong-test-password",
            databaseJson = dbJson,
            settings = settings,
            covers = mapOf("book-1.webp" to coverBytes),
            appVersion = "1.1.0-rc.2",
            dbSchemaVersion = 1,
            bookCount = 1
        )

        assertTrue(EncryptedBackupArchive.isEncryptedBackup(archive))
        // Ensure plaintext secrets are not exposed inside the encrypted archive bytes
        val asText = archive.toString(Charsets.ISO_8859_1)
        assertFalse(asText.contains("nl-secret"))
        assertFalse(asText.contains("bl-token"))

        val unpacked = EncryptedBackupArchive.decryptAndUnpack(archive, "strong-test-password").getOrThrow()
        assertEquals(1, unpacked.manifest.bookCount)
        assertEquals(1, unpacked.manifest.coverCount)
        assertEquals(dbJson, unpacked.databaseJson)
        assertEquals(settings, unpacked.settings)
        assertArrayEquals(coverBytes, unpacked.covers["book-1.webp"])
    }

    @Test
    fun wrongPassphraseAndTamperedCiphertextFailCleanly() {
        val archive = EncryptedBackupArchive.packAndEncrypt(
            passphrase = "correct-horse-battery",
            databaseJson = "{}",
            settings = BackupSettingsSnapshot(),
            covers = emptyMap(),
            appVersion = "1.1.0-rc.2",
            dbSchemaVersion = 1,
            bookCount = 0
        )

        val wrong = EncryptedBackupArchive.decryptAndUnpack(archive, "wrong-password")
        assertTrue(wrong.isFailure)

        val tampered = archive.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        val tamperedResult = EncryptedBackupArchive.decryptAndUnpack(tampered, "correct-horse-battery")
        assertTrue(tamperedResult.isFailure)
    }

    @Test
    fun detectsNonEncryptedBytesAsFalse() {
        assertFalse(EncryptedBackupArchive.isEncryptedBackup("""{"format_version":1}""".toByteArray()))
        assertFalse(EncryptedBackupArchive.isEncryptedBackup(byteArrayOf(1, 2, 3)))
    }
}
