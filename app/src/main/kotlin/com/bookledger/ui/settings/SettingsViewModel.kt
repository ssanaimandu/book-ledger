package com.bookledger.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.BuildConfig
import com.bookledger.data.backup.BackupDestination
import com.bookledger.data.backup.EncryptedBackupPackage
import com.bookledger.data.backup.HomeServerBackupOutcome
import com.bookledger.data.backup.HomeServerBackupSyncManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.notification.DueDateAlarmScheduler
import com.bookledger.data.remote.homeserver.HomeServerAuthException
import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.data.remote.homeserver.HomeServerCircuitBreaker
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.data.remote.homeserver.HomeServerGoogleAuthException
import com.bookledger.data.remote.update.AppUpdateChecker
import com.bookledger.data.remote.update.AppUpdateInfo
import com.bookledger.data.repository.BookRepository
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.DueDateAlarmSettings
import com.bookledger.domain.model.HomeServerConfig
import com.bookledger.ui.theme.AppThemeStyle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BackupActionType {
    BACKUP,
    RESTORE
}

data class PendingBackupExport(
    val destination: BackupDestination,
    val pkg: EncryptedBackupPackage
)

data class PendingDocumentRestore(
    val destination: BackupDestination,
    val filename: String,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingDocumentRestore) return false
        return destination == other.destination &&
            filename == other.filename &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = destination.hashCode()
        result = 31 * result + filename.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

data class PendingGoogleRegistration(
    val baseUrl: String,
    val idToken: String,
    val email: String,
    val suggestedName: String,
    val isReapply: Boolean = false
)

data class SettingsUiState(
    val dayCutoffHour: Int = 0,
    val appThemeStyle: AppThemeStyle = AppThemeStyle.EDITORIAL_BOOKSTORE,
    val dueDateAlarmSettings: DueDateAlarmSettings = DueDateAlarmSettings(),
    val apiKeys: ApiKeysConfig = ApiKeysConfig(),
    val homeServerConfig: HomeServerConfig = HomeServerConfig(),
    val isTestingHomeServer: Boolean = false,
    val isSigningInWithGoogle: Boolean = false,
    val pendingGoogleRegistration: PendingGoogleRegistration? = null,
    val isSubmittingRegistration: Boolean = false,
    val homeServerTestMessage: String? = null,
    val isHomeServerBackupRunning: Boolean = false,
    val backupDestinationPickerAction: BackupActionType? = null,
    val activeBackupDestination: BackupDestination = BackupDestination.SERVER,
    val showHomeServerBackupDialog: Boolean = false,
    val showHomeServerRestoreDialog: Boolean = false,
    val pendingDocumentRestore: PendingDocumentRestore? = null,
    val isLoadingSnapshots: Boolean = false,
    val serverSnapshots: List<HomeServerBackupSnapshotDto> = emptyList(),
    val selectedSnapshotFilename: String? = null,
    val isTestingApi: Boolean = false,
    val apiTestMessage: String? = null,
    val isCheckingUpdate: Boolean = false,
    val appUpdateMessage: String? = null,
    val availableAppUpdate: AppUpdateInfo? = null,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val dbSchemaVersion: Int = BookLedgerDatabase.SCHEMA_VERSION
) {
    val availableBackupDestinations: List<BackupDestination>
        get() = BackupDestination.availableFor(homeServerConfig.isConfigured)
}

sealed interface SettingsUiEffect {
    data class ShowSnackbar(val message: String) : SettingsUiEffect
    data class LaunchCreateBackupDocument(
        val destination: BackupDestination,
        val suggestedFilename: String
    ) : SettingsUiEffect
    data class LaunchOpenBackupDocument(
        val destination: BackupDestination
    ) : SettingsUiEffect
}

class SettingsViewModel(
    private val userPreferences: UserPreferencesRepository,
    private val bookLookupDataSource: BookLookupDataSource,
    private val homeServerClient: HomeServerClient? = null,
    private val homeServerCircuitBreaker: HomeServerCircuitBreaker? = null,
    private val homeServerBackupSyncManager: HomeServerBackupSyncManager? = null,
    private val bookRepository: BookRepository? = null,
    private val dueDateAlarmScheduler: DueDateAlarmScheduler? = null,
    private val appUpdateChecker: AppUpdateChecker? = null,
    private val onShelfChanged: (suspend () -> Unit)? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SettingsUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var pendingBackupExport: PendingBackupExport? = null

    init {
        viewModelScope.launch {
            userPreferences.dayCutoffHour.collect { hour ->
                _uiState.update { it.copy(dayCutoffHour = hour) }
            }
        }
        viewModelScope.launch {
            userPreferences.apiKeys.collect { keys ->
                _uiState.update { it.copy(apiKeys = keys) }
            }
        }
        viewModelScope.launch {
            userPreferences.homeServerConfig.collect { cfg ->
                _uiState.update { it.copy(homeServerConfig = cfg) }
            }
        }
        viewModelScope.launch {
            userPreferences.appThemeStyle.collect { style ->
                _uiState.update { it.copy(appThemeStyle = style) }
            }
        }
        viewModelScope.launch {
            userPreferences.dueDateAlarmSettings.collect { alarm ->
                _uiState.update { it.copy(dueDateAlarmSettings = alarm) }
            }
        }
    }

    fun setAppThemeStyle(style: AppThemeStyle) {
        viewModelScope.launch {
            userPreferences.setAppThemeStyle(style)
            _effects.send(SettingsUiEffect.ShowSnackbar("테마를 '${style.displayName}'(으)로 변경했습니다."))
        }
    }

    fun updateDueDateAlarmSettings(settings: DueDateAlarmSettings) {
        viewModelScope.launch {
            userPreferences.saveDueDateAlarmSettings(settings)
            rescheduleDueDateAlarms(settings)
            val msg = if (settings.enabled) {
                val dayLabel = if (settings.daysBefore == 0) "당일" else "${settings.daysBefore}일 전"
                "반납일 알림 설정: $dayLabel ${settings.hour}시"
            } else {
                "반납일 알림을 껐습니다."
            }
            _effects.send(SettingsUiEffect.ShowSnackbar(msg))
        }
    }

    private suspend fun rescheduleDueDateAlarms(settings: DueDateAlarmSettings) {
        val repo = bookRepository ?: return
        val scheduler = dueDateAlarmScheduler ?: return
        val books = repo.findBooksWithDueDate()
        scheduler.rescheduleAll(books, settings)
    }

    fun saveHomeServerConfig(config: HomeServerConfig) {
        viewModelScope.launch {
            userPreferences.saveHomeServerConfig(config)
            homeServerCircuitBreaker?.reset()
            val syncedNlKey = if (config.isConfigured && homeServerClient != null) {
                homeServerClient.fetchClientConfig(config).getOrNull()?.nlApiKey?.trim().orEmpty()
            } else {
                ""
            }
            if (syncedNlKey.isNotEmpty()) {
                userPreferences.saveNlApiKey(syncedNlKey)
                _effects.send(SettingsUiEffect.ShowSnackbar("홈서버 설정 저장 및 국립중앙도서관 API 키 동기화 완료"))
            } else {
                _effects.send(SettingsUiEffect.ShowSnackbar("홈서버 설정을 저장했습니다."))
            }
        }
    }

    fun signInWithGoogleIdToken(baseUrl: String, idToken: String) {
        val client = homeServerClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSigningInWithGoogle = true, homeServerTestMessage = null) }
            homeServerCircuitBreaker?.reset()
            client.loginWithGoogle(baseUrl, idToken).fold(
                onSuccess = { res ->
                    val normalizedUrl = baseUrl.trim().ifBlank { HomeServerConfig.DEFAULT_BASE_URL }.trimEnd('/')
                    userPreferences.saveHomeServerConfig(
                        HomeServerConfig(
                            enabled = true,
                            baseUrl = normalizedUrl,
                            apiToken = res.apiToken
                        )
                    )
                    val syncedKey = res.nlApiKey.trim()
                    val syncText = if (syncedKey.isNotEmpty()) {
                        userPreferences.saveNlApiKey(syncedKey)
                        " · NL API 키 동기화됨"
                    } else {
                        ""
                    }
                    val msg = "Google 로그인 완료 (${res.displayName} · ${res.email})$syncText"
                    onShelfChanged?.let { sync -> launch { sync() } }
                    _uiState.update {
                        it.copy(
                            isSigningInWithGoogle = false,
                            homeServerTestMessage = msg
                        )
                    }
                    _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                },
                onFailure = { error ->
                    val msg = error.message ?: "Google 로그인에 실패했습니다."
                    if (error is HomeServerGoogleAuthException &&
                        (error.code == "unregistered" || error.code == "registration_rejected")
                    ) {
                        val suggested = error.googleName?.takeIf { it.isNotBlank() }
                            ?: error.email?.substringBefore("@").orEmpty()
                        _uiState.update {
                            it.copy(
                                isSigningInWithGoogle = false,
                                homeServerTestMessage = msg,
                                pendingGoogleRegistration = PendingGoogleRegistration(
                                    baseUrl = baseUrl,
                                    idToken = idToken,
                                    email = error.email.orEmpty(),
                                    suggestedName = suggested,
                                    isReapply = error.code == "registration_rejected"
                                )
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isSigningInWithGoogle = false,
                                homeServerTestMessage = msg
                            )
                        }
                        _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                    }
                }
            )
        }
    }

    fun dismissGoogleRegistrationDialog() {
        _uiState.update { it.copy(pendingGoogleRegistration = null, isSubmittingRegistration = false) }
    }

    fun submitGoogleRegistration(displayName: String, note: String) {
        val client = homeServerClient ?: return
        val pending = _uiState.value.pendingGoogleRegistration ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingRegistration = true) }
            client.submitGoogleRegistrationRequest(
                baseUrl = pending.baseUrl,
                idToken = pending.idToken,
                displayName = displayName.trim(),
                note = note.trim()
            ).fold(
                onSuccess = { res ->
                    val msg = res.message.ifBlank {
                        "가입 신청이 접수되었습니다. 관리자 승인 후 다시 Google 로그인해 주세요."
                    }
                    _uiState.update {
                        it.copy(
                            pendingGoogleRegistration = null,
                            isSubmittingRegistration = false,
                            homeServerTestMessage = msg
                        )
                    }
                    _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                },
                onFailure = { error ->
                    val msg = error.message ?: "가입 신청에 실패했습니다."
                    _uiState.update { it.copy(isSubmittingRegistration = false) }
                    _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                }
            )
        }
    }

    fun onGoogleSignInError(message: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(homeServerTestMessage = message) }
            _effects.send(SettingsUiEffect.ShowSnackbar(message))
        }
    }

    fun testHomeServerConnection(draftConfig: HomeServerConfig) {
        val client = homeServerClient ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingHomeServer = true, homeServerTestMessage = null) }
            homeServerCircuitBreaker?.reset()
            client.checkHealth(draftConfig).fold(
                onSuccess = { health ->
                    if (health.authenticated == false) {
                        _uiState.update {
                            it.copy(
                                isTestingHomeServer = false,
                                homeServerTestMessage = "토큰 오류 (401): API 토큰을 확인해 주세요."
                            )
                        }
                        return@fold
                    }
                    userPreferences.saveHomeServerConfig(draftConfig)
                    val syncedNlKey = if (draftConfig.isConfigured) {
                        client.fetchClientConfig(draftConfig).getOrNull()?.nlApiKey?.trim().orEmpty()
                    } else {
                        ""
                    }
                    val syncText = if (syncedNlKey.isNotEmpty()) {
                        userPreferences.saveNlApiKey(syncedNlKey)
                        " · NL API 키 동기화됨"
                    } else {
                        ""
                    }
                    val llmText = if (health.litellm == "reachable") "LiteLLM 정상" else "LiteLLM ${health.litellm}"
                    val nlText = if (health.nlApiConfigured) "NL API 설정됨" else "NL API 미설정"
                    val userText = health.userId ?: "미인증"
                    _uiState.update {
                        it.copy(
                            isTestingHomeServer = false,
                            homeServerTestMessage = "연결 및 저장됨 (사용자: $userText, v${health.version}) · $llmText · $nlText$syncText"
                        )
                    }
                },
                onFailure = { error ->
                    val msg = when (error) {
                        is HomeServerAuthException -> "토큰 오류 (401): API 토큰을 확인해 주세요."
                        else -> "연결 불가: ${error.message}"
                    }
                    _uiState.update { it.copy(isTestingHomeServer = false, homeServerTestMessage = msg) }
                }
            )
        }
    }

    fun requestBackupDestinationPicker() {
        _uiState.update { it.copy(backupDestinationPickerAction = BackupActionType.BACKUP) }
    }

    fun requestRestoreDestinationPicker() {
        _uiState.update { it.copy(backupDestinationPickerAction = BackupActionType.RESTORE) }
    }

    fun dismissBackupDestinationPicker() {
        _uiState.update { it.copy(backupDestinationPickerAction = null) }
    }

    fun selectBackupDestination(destination: BackupDestination) {
        val action = _uiState.value.backupDestinationPickerAction ?: return
        _uiState.update { it.copy(backupDestinationPickerAction = null) }
        when (action) {
            BackupActionType.BACKUP -> {
                _uiState.update {
                    it.copy(
                        activeBackupDestination = destination,
                        showHomeServerBackupDialog = true
                    )
                }
            }
            BackupActionType.RESTORE -> {
                when (destination) {
                    BackupDestination.SERVER -> requestHomeServerRestoreDialog()
                    BackupDestination.LOCAL, BackupDestination.CLOUD -> {
                        viewModelScope.launch {
                            _effects.send(SettingsUiEffect.LaunchOpenBackupDocument(destination))
                        }
                    }
                }
            }
        }
    }

    fun requestHomeServerBackupDialog() {
        _uiState.update {
            it.copy(
                activeBackupDestination = BackupDestination.SERVER,
                showHomeServerBackupDialog = true
            )
        }
    }

    fun dismissHomeServerBackupDialog() {
        _uiState.update { it.copy(showHomeServerBackupDialog = false) }
    }

    fun confirmEncryptedBackup(passphrase: String) {
        val destination = _uiState.value.activeBackupDestination
        if (destination == BackupDestination.SERVER) {
            confirmHomeServerBackup(passphrase)
            return
        }
        val syncManager = homeServerBackupSyncManager ?: return
        _uiState.update { it.copy(showHomeServerBackupDialog = false, isHomeServerBackupRunning = true) }
        viewModelScope.launch {
            syncManager.createEncryptedBackupPackage(passphrase = passphrase).fold(
                onSuccess = { pkg ->
                    pendingBackupExport = PendingBackupExport(destination = destination, pkg = pkg)
                    _uiState.update { it.copy(isHomeServerBackupRunning = false) }
                    _effects.send(
                        SettingsUiEffect.LaunchCreateBackupDocument(
                            destination = destination,
                            suggestedFilename = pkg.filename
                        )
                    )
                },
                onFailure = { error ->
                    _uiState.update { it.copy(isHomeServerBackupRunning = false) }
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "${destination.displayName} 백업 준비 실패: ${error.message}"
                        )
                    )
                }
            )
        }
    }

    fun consumePendingBackupExport(): PendingBackupExport? {
        val current = pendingBackupExport
        pendingBackupExport = null
        return current
    }

    fun onBackupDocumentExportSuccess(
        destination: BackupDestination,
        filename: String,
        bookCount: Int
    ) {
        viewModelScope.launch {
            _effects.send(
                SettingsUiEffect.ShowSnackbar(
                    "${destination.displayName} 백업 완료: 도서 ${bookCount}권 ($filename)"
                )
            )
        }
    }

    fun onBackupDocumentExportCancelled() {
        pendingBackupExport = null
    }

    fun onBackupDocumentExportFailure(destination: BackupDestination, message: String) {
        pendingBackupExport = null
        viewModelScope.launch {
            _effects.send(
                SettingsUiEffect.ShowSnackbar("${destination.displayName} 백업 저장 실패: $message")
            )
        }
    }

    fun onRestoreDocumentLoaded(
        destination: BackupDestination,
        filename: String,
        bytes: ByteArray
    ) {
        _uiState.update {
            it.copy(
                pendingDocumentRestore = PendingDocumentRestore(
                    destination = destination,
                    filename = filename,
                    bytes = bytes
                )
            )
        }
    }

    fun onRestoreDocumentLoadFailure(destination: BackupDestination, message: String) {
        viewModelScope.launch {
            _effects.send(
                SettingsUiEffect.ShowSnackbar("${destination.displayName} 백업 파일 읽기 실패: $message")
            )
        }
    }

    fun dismissDocumentRestoreDialog() {
        _uiState.update { it.copy(pendingDocumentRestore = null) }
    }

    fun confirmDocumentRestore(passphrase: String) {
        val syncManager = homeServerBackupSyncManager ?: return
        val pending = _uiState.value.pendingDocumentRestore ?: return
        _uiState.update { it.copy(pendingDocumentRestore = null, isHomeServerBackupRunning = true) }
        viewModelScope.launch {
            syncManager.restoreEncryptedBytes(bytes = pending.bytes, passphrase = passphrase).fold(
                onSuccess = { summary ->
                    val extra = buildList {
                        if (summary.restoredCovers > 0) add("표지 ${summary.restoredCovers}장")
                        if (summary.restoredSettings) add("설정 포함")
                        if (!summary.wasEncrypted) add("기존 평문 백업")
                    }.joinToString(", ")
                    rescheduleDueDateAlarms(userPreferences.getDueDateAlarmSettings())
                    onShelfChanged?.let { sync -> launch { sync() } }
                    val suffix = if (extra.isNotEmpty()) " ($extra)" else ""
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "${pending.destination.displayName} 복원 완료: 도서 ${summary.counts.books}권, 기록 ${summary.counts.readingLogs}건$suffix"
                        )
                    )
                },
                onFailure = { error ->
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "${pending.destination.displayName} 복원 실패 (기존 데이터 유지): ${error.message}"
                        )
                    )
                }
            )
            _uiState.update { it.copy(isHomeServerBackupRunning = false) }
        }
    }

    fun confirmHomeServerBackup(passphrase: String) {
        val syncManager = homeServerBackupSyncManager ?: return
        _uiState.update { it.copy(showHomeServerBackupDialog = false, isHomeServerBackupRunning = true) }
        viewModelScope.launch {
            syncManager.backupEncryptedNow(passphrase = passphrase, mode = "manual").fold(
                onSuccess = { outcome ->
                    val message = when (outcome) {
                        is HomeServerBackupOutcome.Uploaded ->
                            "암호화 백업 완료: 도서 ${outcome.snapshot.bookCount}권 (${outcome.snapshot.filename})"
                        HomeServerBackupOutcome.SkippedEmpty ->
                            "도서가 0권이어서 자동 백업을 건너뛰었습니다."
                    }
                    _effects.send(SettingsUiEffect.ShowSnackbar(message))
                },
                onFailure = { error ->
                    val message = if (error is HomeServerAuthException) {
                        "홈서버 토큰 오류 (401): 설정의 API 토큰을 확인하세요."
                    } else {
                        "홈서버 백업 실패: ${error.message}"
                    }
                    _effects.send(SettingsUiEffect.ShowSnackbar(message))
                }
            )
            _uiState.update { it.copy(isHomeServerBackupRunning = false) }
        }
    }

    fun backupToHomeServer() {
        requestHomeServerBackupDialog()
    }

    fun requestHomeServerRestoreDialog() {
        _uiState.update {
            it.copy(
                showHomeServerRestoreDialog = true,
                isLoadingSnapshots = true,
                serverSnapshots = emptyList(),
                selectedSnapshotFilename = null
            )
        }
        val syncManager = homeServerBackupSyncManager ?: return
        viewModelScope.launch {
            syncManager.listServerSnapshots().fold(
                onSuccess = { list ->
                    _uiState.update {
                        it.copy(
                            isLoadingSnapshots = false,
                            serverSnapshots = list,
                            selectedSnapshotFilename = list.firstOrNull()?.filename
                        )
                    }
                },
                onFailure = {
                    _uiState.update { it.copy(isLoadingSnapshots = false) }
                }
            )
        }
    }

    fun selectServerSnapshot(filename: String) {
        _uiState.update { it.copy(selectedSnapshotFilename = filename) }
    }

    fun dismissHomeServerRestoreDialog() {
        _uiState.update { it.copy(showHomeServerRestoreDialog = false) }
    }

    fun confirmHomeServerRestore(passphrase: String) {
        val syncManager = homeServerBackupSyncManager ?: return
        val chosenFilename = _uiState.value.selectedSnapshotFilename
        _uiState.update { it.copy(showHomeServerRestoreDialog = false, isHomeServerBackupRunning = true) }
        viewModelScope.launch {
            syncManager.restoreSnapshotEncrypted(filename = chosenFilename, passphrase = passphrase).fold(
                onSuccess = { summary ->
                    val extra = buildList {
                        if (summary.restoredCovers > 0) add("표지 ${summary.restoredCovers}장")
                        if (summary.restoredSettings) add("설정 포함")
                        if (!summary.wasEncrypted) add("기존 평문 백업")
                    }.joinToString(", ")
                    rescheduleDueDateAlarms(userPreferences.getDueDateAlarmSettings())
                    onShelfChanged?.let { sync -> launch { sync() } }
                    val suffix = if (extra.isNotEmpty()) " ($extra)" else ""
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "홈서버 복원 완료: 도서 ${summary.counts.books}권, 기록 ${summary.counts.readingLogs}건$suffix"
                        )
                    )
                },
                onFailure = { error ->
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar("홈서버 복원 실패 (기존 데이터 유지): ${error.message}")
                    )
                }
            )
            _uiState.update { it.copy(isHomeServerBackupRunning = false) }
        }
    }

    fun setDayCutoffHour(hour: Int) {
        viewModelScope.launch {
            userPreferences.setDayCutoffHour(hour)
            _effects.send(SettingsUiEffect.ShowSnackbar("하루 마감 시각을 ${hour}시로 설정했습니다."))
        }
    }

    fun saveApiKeys(config: ApiKeysConfig) {
        viewModelScope.launch {
            userPreferences.saveApiKeys(config)
            _effects.send(SettingsUiEffect.ShowSnackbar("국립중앙도서관 API 키를 저장했습니다."))
        }
    }

    fun testBookApi() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingApi = true, apiTestMessage = null) }
            bookLookupDataSource.findByIsbn("9788966260959").fold(
                onSuccess = { metadata ->
                    val message = if (metadata != null) {
                        "연결 성공: '${metadata.title}' 조회됨"
                    } else {
                        "연결 성공 (샘플 도서 결과 없음)"
                    }
                    _uiState.update { it.copy(isTestingApi = false, apiTestMessage = message) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isTestingApi = false,
                            apiTestMessage = "연결 실패: ${error.message}"
                        )
                    }
                }
            )
        }
    }

    fun checkForAppUpdate() {
        val checker = appUpdateChecker ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdate = true, appUpdateMessage = null) }
            checker.checkLatestRelease(currentVersion = _uiState.value.appVersion).fold(
                onSuccess = { info ->
                    if (info.hasUpdate) {
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                availableAppUpdate = info,
                                appUpdateMessage = "새 버전 v${info.latestVersion}이 있습니다."
                            )
                        }
                    } else {
                        val msg = "현재 최신 버전(v${info.currentVersion})을 사용 중입니다."
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                availableAppUpdate = null,
                                appUpdateMessage = msg
                            )
                        }
                        _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                    }
                },
                onFailure = { error ->
                    val msg = "업데이트 확인 실패: ${error.message}"
                    _uiState.update { it.copy(isCheckingUpdate = false, appUpdateMessage = msg) }
                    _effects.send(SettingsUiEffect.ShowSnackbar(msg))
                }
            )
        }
    }

    fun dismissAppUpdateDialog() {
        _uiState.update { it.copy(availableAppUpdate = null) }
    }
}
