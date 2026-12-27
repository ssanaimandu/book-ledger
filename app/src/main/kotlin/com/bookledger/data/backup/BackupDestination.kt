package com.bookledger.data.backup

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class BackupDestination(
    val displayName: String,
    val backupDescription: String,
    val restoreDescription: String
) {
    SERVER(
        displayName = "홈서버",
        backupDescription = "연동된 개인 홈서버에 암호화 백업(.blbak)을 업로드합니다.",
        restoreDescription = "홈서버에 저장된 백업 시점을 선택해 복원합니다."
    ),
    LOCAL(
        displayName = "로컬 저장소",
        backupDescription = "기기의 로컬 폴더(다운로드·문서 등)에 .blbak 파일로 저장합니다.",
        restoreDescription = "기기에 저장된 .blbak 백업 파일을 선택해 복원합니다."
    ),
    CLOUD(
        displayName = "클라우드 드라이브",
        backupDescription = "Google Drive·OneDrive 등 클라우드 드라이브에 .blbak 파일로 저장합니다.",
        restoreDescription = "클라우드 드라이브에 저장된 .blbak 백업 파일을 불러와 복원합니다."
    );

    companion object {
        private val FILENAME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

        fun availableFor(isServerConfigured: Boolean): List<BackupDestination> =
            if (isServerConfigured) {
                listOf(SERVER, LOCAL, CLOUD)
            } else {
                listOf(LOCAL, CLOUD)
            }

        fun defaultBackupFilename(now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): String {
            val ts = now.atZone(zoneId).format(FILENAME_FORMATTER)
            return "bookledger_backup_${ts}.blbak"
        }
    }
}
