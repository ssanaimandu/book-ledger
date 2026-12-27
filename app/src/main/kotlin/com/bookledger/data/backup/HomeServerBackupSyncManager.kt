package com.bookledger.data.backup

import com.bookledger.data.local.file.CoverImageManager
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.HomeServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

sealed interface HomeServerBackupOutcome {
    data class Uploaded(val snapshot: HomeServerBackupSnapshotDto) : HomeServerBackupOutcome
    data object SkippedEmpty : HomeServerBackupOutcome
}

data class FullRestoreSummary(
    val counts: BackupCounts,
    val restoredCovers: Int,
    val restoredSettings: Boolean,
    val wasEncrypted: Boolean
)

data class EncryptedBackupPackage(
    val bytes: ByteArray,
    val filename: String,
    val bookCount: Int,
    val schemaVersion: Int,
    val appVersion: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedBackupPackage) return false
        return bytes.contentEquals(other.bytes) &&
            filename == other.filename &&
            bookCount == other.bookCount &&
            schemaVersion == other.schemaVersion &&
            appVersion == other.appVersion
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + filename.hashCode()
        result = 31 * result + bookCount
        result = 31 * result + schemaVersion
        result = 31 * result + appVersion.hashCode()
        return result
    }
}

class HomeServerBackupSyncManager(
    private val backupManager: BackupManager,
    private val homeServerClient: HomeServerClient,
    private val userPreferences: UserPreferencesRepository? = null,
    private val coverImageManager: CoverImageManager? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun backupNow(mode: String = "manual"): Result<HomeServerBackupOutcome> {
        val rawJson = runCatching { backupManager.exportToJson() }
            .getOrElse { return Result.failure(it) }

        val bookCount = runCatching {
            json.decodeFromString<BackupEnvelope>(rawJson).counts.books
        }.getOrDefault(0)

        // Review #2 guard: never auto-upload a 0-book snapshot
        if (mode == "auto" && bookCount == 0) {
            return Result.success(HomeServerBackupOutcome.SkippedEmpty)
        }

        return homeServerClient.uploadBackup(rawJson = rawJson, mode = mode)
            .map { HomeServerBackupOutcome.Uploaded(it) }
    }

    suspend fun createEncryptedBackupPackage(
        passphrase: String
    ): Result<EncryptedBackupPackage> {
        if (passphrase.length < EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH) {
            return Result.failure(
                IllegalArgumentException("백업 암호는 ${EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH}자 이상 입력해 주세요.")
            )
        }

        val rawJson = runCatching { backupManager.exportToJson() }
            .getOrElse { return Result.failure(it) }

        val envelope = runCatching { json.decodeFromString<BackupEnvelope>(rawJson) }
            .getOrElse { return Result.failure(it) }

        val settingsSnapshot = captureSettingsSnapshot()
        val covers = withContext(Dispatchers.IO) {
            coverImageManager?.listCoverFiles()
                ?.associate { file -> file.name to file.readBytes() }
                .orEmpty()
        }

        val archiveBytes = runCatching {
            EncryptedBackupArchive.packAndEncrypt(
                passphrase = passphrase,
                databaseJson = rawJson,
                settings = settingsSnapshot,
                covers = covers,
                appVersion = envelope.appVersion,
                dbSchemaVersion = envelope.dbSchemaVersion,
                bookCount = envelope.counts.books
            )
        }.getOrElse { return Result.failure(it) }

        return Result.success(
            EncryptedBackupPackage(
                bytes = archiveBytes,
                filename = BackupDestination.defaultBackupFilename(),
                bookCount = envelope.counts.books,
                schemaVersion = envelope.dbSchemaVersion,
                appVersion = envelope.appVersion
            )
        )
    }

    suspend fun backupEncryptedNow(
        passphrase: String,
        mode: String = "manual"
    ): Result<HomeServerBackupOutcome> {
        val pkg = createEncryptedBackupPackage(passphrase)
            .getOrElse { return Result.failure(it) }

        if (mode == "auto" && pkg.bookCount == 0) {
            return Result.success(HomeServerBackupOutcome.SkippedEmpty)
        }

        return homeServerClient.uploadEncryptedBackup(
            bytes = pkg.bytes,
            bookCount = pkg.bookCount,
            schemaVersion = pkg.schemaVersion,
            appVersion = pkg.appVersion,
            mode = mode
        ).map { HomeServerBackupOutcome.Uploaded(it) }
    }

    suspend fun restoreLatest(): Result<BackupCounts> {
        val rawJson = homeServerClient.downloadLatestBackup()
            .getOrElse { return Result.failure(it) }
        return backupManager.restoreFromJson(rawJson)
    }

    suspend fun listServerSnapshots(): Result<List<HomeServerBackupSnapshotDto>> =
        homeServerClient.listBackups()

    suspend fun restoreLatestEncrypted(passphrase: String): Result<FullRestoreSummary> =
        restoreSnapshotEncrypted(filename = null, passphrase = passphrase)

    suspend fun restoreSnapshotEncrypted(
        filename: String?,
        passphrase: String
    ): Result<FullRestoreSummary> {
        val bytes = if (filename.isNullOrBlank()) {
            homeServerClient.downloadLatestBackupBytes()
        } else {
            homeServerClient.downloadBackupBytesByFilename(filename)
        }.getOrElse { return Result.failure(it) }

        return restoreEncryptedBytes(bytes = bytes, passphrase = passphrase)
    }

    suspend fun restoreEncryptedBytes(
        bytes: ByteArray,
        passphrase: String
    ): Result<FullRestoreSummary> {
        if (!EncryptedBackupArchive.isEncryptedBackup(bytes)) {
            // Backward-compatible fallback for legacy plain JSON snapshots
            val rawJson = bytes.toString(Charsets.UTF_8)
            return backupManager.restoreFromJson(rawJson).map { counts ->
                FullRestoreSummary(
                    counts = counts,
                    restoredCovers = 0,
                    restoredSettings = false,
                    wasEncrypted = false
                )
            }
        }

        // Decrypt and validate BEFORE touching local DB, covers, or settings
        val payload = EncryptedBackupArchive.decryptAndUnpack(bytes, passphrase)
            .getOrElse { return Result.failure(it) }

        val counts = backupManager.restoreFromJson(
            rawJson = payload.databaseJson,
            preserveCoverPaths = true
        ).getOrElse { return Result.failure(it) }

        var restoredCovers = 0
        if (coverImageManager != null) {
            withContext(Dispatchers.IO) {
                coverImageManager.clearAllCovers()
                payload.covers.forEach { (fileName, imageBytes) ->
                    if (coverImageManager.writeCoverFile(fileName, imageBytes) != null) {
                        restoredCovers++
                    }
                }
            }
        }

        val restoredSettings = if (payload.settings != null && userPreferences != null) {
            applySettingsSnapshot(payload.settings)
            true
        } else {
            false
        }

        return Result.success(
            FullRestoreSummary(
                counts = counts,
                restoredCovers = restoredCovers,
                restoredSettings = restoredSettings,
                wasEncrypted = true
            )
        )
    }

    private suspend fun captureSettingsSnapshot(): BackupSettingsSnapshot {
        val prefs = userPreferences ?: return BackupSettingsSnapshot()
        val apiKeys = prefs.getApiKeys()
        val hs = prefs.getHomeServerConfig()
        return BackupSettingsSnapshot(
            dayCutoffHour = prefs.getDayCutoffHour(),
            nlApiKey = apiKeys.nlApiKey,
            homeServerEnabled = hs.enabled,
            homeServerBaseUrl = hs.baseUrl,
            homeServerApiToken = hs.apiToken,
            homeServerAutoBackup = hs.autoBackupEnabled,
            homeServerFallbackDirect = hs.fallbackToDirectKeys
        )
    }

    private suspend fun applySettingsSnapshot(snapshot: BackupSettingsSnapshot) {
        val prefs = userPreferences ?: return
        prefs.setDayCutoffHour(snapshot.dayCutoffHour.coerceIn(0, 4))
        prefs.saveApiKeys(
            ApiKeysConfig(
                nlApiKey = snapshot.nlApiKey
            )
        )
        prefs.saveHomeServerConfig(
            HomeServerConfig(
                enabled = snapshot.homeServerEnabled,
                baseUrl = snapshot.homeServerBaseUrl,
                apiToken = snapshot.homeServerApiToken,
                autoBackupEnabled = snapshot.homeServerAutoBackup,
                fallbackToDirectKeys = snapshot.homeServerFallbackDirect
            )
        )
    }
}
