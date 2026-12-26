package com.bookledger.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.BuildConfig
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
    val showHomeServerBackupDialog: Boolean = false,
    val showHomeServerRestoreDialog: Boolean = false,
    val isLoadingSnapshots: Boolean = false,
    val serverSnapshots: List<HomeServerBackupSnapshotDto> = emptyList(),
    val selectedSnapshotFilename: String? = null,
    val isTestingApi: Boolean = false,
    val apiTestMessage: String? = null,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val dbSchemaVersion: Int = BookLedgerDatabase.SCHEMA_VERSION
)

sealed interface SettingsUiEffect {
    data class ShowSnackbar(val message: String) : SettingsUiEffect
}

class SettingsViewModel(
    private val userPreferences: UserPreferencesRepository,
    private val bookLookupDataSource: BookLookupDataSource,
    private val homeServerClient: HomeServerClient? = null,
    private val homeServerCircuitBreaker: HomeServerCircuitBreaker? = null,
    private val homeServerBackupSyncManager: HomeServerBackupSyncManager? = null,
    private val bookRepository: BookRepository? = null,
    private val dueDateAlarmScheduler: DueDateAlarmScheduler? = null,
    private val onShelfChanged: (suspend () -> Unit)? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SettingsUiEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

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

    fun requestHomeServerBackupDialog() {
        _uiState.update { it.copy(showHomeServerBackupDialog = true) }
    }

    fun dismissHomeServerBackupDialog() {
        _uiState.update { it.copy(showHomeServerBackupDialog = false) }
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
}
