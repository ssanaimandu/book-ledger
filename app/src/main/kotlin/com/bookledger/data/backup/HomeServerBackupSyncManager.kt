package com.bookledger.data.backup

import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.data.remote.homeserver.HomeServerClient
import kotlinx.serialization.json.Json

sealed interface HomeServerBackupOutcome {
    data class Uploaded(val snapshot: HomeServerBackupSnapshotDto) : HomeServerBackupOutcome
    data object SkippedEmpty : HomeServerBackupOutcome
}

class HomeServerBackupSyncManager(
    private val backupManager: BackupManager,
    private val homeServerClient: HomeServerClient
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

    suspend fun restoreLatest(): Result<BackupCounts> {
        val rawJson = homeServerClient.downloadLatestBackup()
            .getOrElse { return Result.failure(it) }
        return backupManager.restoreFromJson(rawJson)
    }
}
