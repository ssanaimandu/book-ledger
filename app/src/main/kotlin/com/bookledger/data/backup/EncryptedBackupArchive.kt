package com.bookledger.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EncryptedBackupManifest(
    val formatVersion: Int = 1,
    val appVersion: String,
    val dbSchemaVersion: Int,
    val bookCount: Int,
    val coverCount: Int,
    val exportedAt: String
)

@Serializable
data class BackupSettingsSnapshot(
    val dayCutoffHour: Int = 0,
    val nlApiKey: String = "",
    val geminiApiKey: String = "",
    val openRouterApiKey: String = "",
    val engineOrder: List<String> = emptyList(),
    val geminiModels: List<String> = emptyList(),
    val openRouterModels: List<String> = emptyList(),
    val homeServerEnabled: Boolean = false,
    val homeServerBaseUrl: String = "",
    val homeServerApiToken: String = "",
    val homeServerAutoBackup: Boolean = false,
    val homeServerFallbackDirect: Boolean = true
)

data class DecryptedBackupPayload(
    val manifest: EncryptedBackupManifest,
    val databaseJson: String,
    val settings: BackupSettingsSnapshot?,
    val covers: Map<String, ByteArray>
)

/**
 * Single-file encrypted full backup format (`.blbak`):
 * [MAGIC: "BLBK" (4B)] [VERSION: 0x01 (1B)] [SALT: 16B] [IV: 12B] [AES-256-GCM ciphertext of ZIP]
 *
 * Inside the ZIP:
 * - manifest.json
 * - database.json
 * - settings.json
 * - covers/<fileName>
 */
object EncryptedBackupArchive {
    private val MAGIC = byteArrayOf('B'.code.toByte(), 'L'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    private const val FORMAT_VERSION: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val HEADER_BYTES = 4 + 1 + SALT_BYTES + IV_BYTES
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val MAX_ENTRY_BYTES = 10 * 1024 * 1024

    const val MIN_PASSPHRASE_LENGTH = 4

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isEncryptedBackup(bytes: ByteArray): Boolean {
        if (bytes.size < HEADER_BYTES) return false
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) return false
        }
        return true
    }

    fun packAndEncrypt(
        passphrase: String,
        databaseJson: String,
        settings: BackupSettingsSnapshot,
        covers: Map<String, ByteArray>,
        appVersion: String,
        dbSchemaVersion: Int,
        bookCount: Int
    ): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "백업 암호는 ${MIN_PASSPHRASE_LENGTH}자 이상 입력해 주세요."
        }

        val manifest = EncryptedBackupManifest(
            formatVersion = 1,
            appVersion = appVersion,
            dbSchemaVersion = dbSchemaVersion,
            bookCount = bookCount,
            coverCount = covers.size,
            exportedAt = Instant.now().toString()
        )

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                writeEntry(zos, "manifest.json", json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                writeEntry(zos, "database.json", databaseJson.toByteArray(Charsets.UTF_8))
                writeEntry(zos, "settings.json", json.encodeToString(settings).toByteArray(Charsets.UTF_8))
                covers.forEach { (fileName, content) ->
                    val safeName = sanitizeCoverFileName(fileName)
                        ?: throw IllegalArgumentException("잘못된 표지 파일 이름입니다: $fileName")
                    writeEntry(zos, "covers/$safeName", content)
                }
            }
            baos.toByteArray()
        }

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(zipBytes)

        return ByteArrayOutputStream(HEADER_BYTES + ciphertext.size).use { out ->
            out.write(MAGIC)
            out.write(FORMAT_VERSION.toInt())
            out.write(salt)
            out.write(iv)
            out.write(ciphertext)
            out.toByteArray()
        }
    }

    fun decryptAndUnpack(
        archiveBytes: ByteArray,
        passphrase: String
    ): Result<DecryptedBackupPayload> = runCatching {
        require(isEncryptedBackup(archiveBytes)) { "올바른 암호화 백업 파일(.blbak)이 아닙니다." }
        val version = archiveBytes[4]
        require(version == FORMAT_VERSION) { "지원하지 않는 백업 포맷 버전입니다: $version" }
        require(passphrase.isNotEmpty()) { "복호화 암호를 입력해 주세요." }

        val saltOffset = 5
        val ivOffset = saltOffset + SALT_BYTES
        val cipherOffset = ivOffset + IV_BYTES

        val salt = archiveBytes.copyOfRange(saltOffset, ivOffset)
        val iv = archiveBytes.copyOfRange(ivOffset, cipherOffset)
        val ciphertext = archiveBytes.copyOfRange(cipherOffset, archiveBytes.size)

        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

        val zipBytes = try {
            cipher.doFinal(ciphertext)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("암호가 올바르지 않거나 백업 파일이 손상되었습니다.")
        }

        var manifestJson: String? = null
        var databaseJson: String? = null
        var settingsJson: String? = null
        val covers = linkedMapOf<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val entryBytes = readBounded(zis, MAX_ENTRY_BYTES)
                when {
                    entry.name == "manifest.json" -> manifestJson = entryBytes.toString(Charsets.UTF_8)
                    entry.name == "database.json" -> databaseJson = entryBytes.toString(Charsets.UTF_8)
                    entry.name == "settings.json" -> settingsJson = entryBytes.toString(Charsets.UTF_8)
                    entry.name.startsWith("covers/") -> {
                        val fileName = sanitizeCoverFileName(entry.name.removePrefix("covers/"))
                        if (fileName != null && entryBytes.isNotEmpty()) {
                            covers[fileName] = entryBytes
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        val dbPayload = databaseJson ?: throw IllegalArgumentException("백업 파일에 database.json 이 없습니다.")
        val manifest = manifestJson?.let {
            json.decodeFromString(EncryptedBackupManifest.serializer(), it)
        } ?: throw IllegalArgumentException("백업 파일에 manifest.json 이 없습니다.")
        val settings = settingsJson?.let {
            json.decodeFromString(BackupSettingsSnapshot.serializer(), it)
        }

        DecryptedBackupPayload(
            manifest = manifest,
            databaseJson = dbPayload,
            settings = settings,
            covers = covers
        )
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(derived, "AES")
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name)
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun readBounded(zis: ZipInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zis.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("백업 파일 내부 항목이 허용 용량을 초과했습니다.")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun sanitizeCoverFileName(raw: String): String? {
        if (raw.isBlank() || raw.contains('/') || raw.contains('\\') || raw.contains("..")) return null
        return raw
    }
}
