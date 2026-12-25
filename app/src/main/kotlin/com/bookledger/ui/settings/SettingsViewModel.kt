package com.bookledger.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bookledger.BuildConfig
import com.bookledger.data.backup.BackupManager
import com.bookledger.data.backup.HomeServerBackupOutcome
import com.bookledger.data.backup.HomeServerBackupSyncManager
import com.bookledger.data.local.db.BookLedgerDatabase
import com.bookledger.data.local.prefs.UserPreferencesRepository
import com.bookledger.data.remote.homeserver.HomeServerAuthException
import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.data.remote.homeserver.HomeServerCircuitBreaker
import com.bookledger.data.remote.homeserver.HomeServerClient
import com.bookledger.domain.lookup.BookLookupDataSource
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.CoverRecognitionEngine
import com.bookledger.domain.model.HomeServerConfig
import com.bookledger.domain.model.RecognitionSettingsHelper
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val dayCutoffHour: Int = 0,
    val apiKeys: ApiKeysConfig = ApiKeysConfig(),
    val homeServerConfig: HomeServerConfig = HomeServerConfig(),
    val isTestingHomeServer: Boolean = false,
    val homeServerTestMessage: String? = null,
    val isHomeServerBackupRunning: Boolean = false,
    val showHomeServerBackupDialog: Boolean = false,
    val showHomeServerRestoreDialog: Boolean = false,
    val isLoadingSnapshots: Boolean = false,
    val serverSnapshots: List<HomeServerBackupSnapshotDto> = emptyList(),
    val selectedSnapshotFilename: String? = null,
    val engineOrder: List<CoverRecognitionEngine> = RecognitionSettingsHelper.DEFAULT_ENGINE_ORDER,
    val geminiModels: List<String> = RecognitionSettingsHelper.DEFAULT_GEMINI_MODELS,
    val openRouterModels: List<String> = RecognitionSettingsHelper.DEFAULT_OPENROUTER_MODELS,
    val isBackupRunning: Boolean = false,
    val isTestingApi: Boolean = false,
    val apiTestMessage: String? = null,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val dbSchemaVersion: Int = BookLedgerDatabase.SCHEMA_VERSION,
    val pendingRestoreUri: Uri? = null
)

sealed interface SettingsUiEffect {
    data class ShowSnackbar(val message: String) : SettingsUiEffect
}

class SettingsViewModel(
    private val userPreferences: UserPreferencesRepository,
    private val backupManager: BackupManager,
    private val bookLookupDataSource: BookLookupDataSource,
    private val homeServerClient: HomeServerClient? = null,
    private val homeServerCircuitBreaker: HomeServerCircuitBreaker? = null,
    private val homeServerBackupSyncManager: HomeServerBackupSyncManager? = null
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
            userPreferences.recognitionEngineOrder.collect { order ->
                _uiState.update { it.copy(engineOrder = order) }
            }
        }
        viewModelScope.launch {
            userPreferences.geminiModels.collect { models ->
                _uiState.update { it.copy(geminiModels = models) }
            }
        }
        viewModelScope.launch {
            userPreferences.openRouterModels.collect { models ->
                _uiState.update { it.copy(openRouterModels = models) }
            }
        }
        viewModelScope.launch {
            userPreferences.homeServerConfig.collect { cfg ->
                _uiState.update { it.copy(homeServerConfig = cfg) }
            }
        }
    }

    fun saveHomeServerConfig(config: HomeServerConfig) {
        viewModelScope.launch {
            userPreferences.saveHomeServerConfig(config)
            homeServerCircuitBreaker?.reset()
            _effects.send(SettingsUiEffect.ShowSnackbar("홈서버 설정을 저장했습니다."))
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
                    val llmText = if (health.litellm == "reachable") "LiteLLM 정상" else "LiteLLM ${health.litellm}"
                    val nlText = if (health.nlApiConfigured) "NL API 설정됨" else "NL API 미설정"
                    val userText = health.userId ?: "미인증"
                    _uiState.update {
                        it.copy(
                            isTestingHomeServer = false,
                            homeServerTestMessage = "연결 및 저장됨 (사용자: $userText, v${health.version}) · $llmText · $nlText"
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
            _effects.send(SettingsUiEffect.ShowSnackbar("API 키를 저장했습니다."))
        }
    }

    fun moveEngine(index: Int, delta: Int) {
        val updated = RecognitionSettingsHelper.moveItem(_uiState.value.engineOrder, index, delta)
        if (updated == _uiState.value.engineOrder) return
        viewModelScope.launch {
            userPreferences.setRecognitionEngineOrder(updated)
        }
    }

    fun moveGeminiModel(index: Int, delta: Int) {
        val updated = RecognitionSettingsHelper.moveItem(_uiState.value.geminiModels, index, delta)
        if (updated == _uiState.value.geminiModels) return
        viewModelScope.launch {
            userPreferences.setGeminiModels(updated)
        }
    }

    fun addGeminiModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        val updated = (_uiState.value.geminiModels + trimmed).distinct()
        viewModelScope.launch {
            userPreferences.setGeminiModels(updated)
            _effects.send(SettingsUiEffect.ShowSnackbar("Gemini 모델을 추가했습니다."))
        }
    }

    fun removeGeminiModel(index: Int) {
        val current = _uiState.value.geminiModels
        if (current.size <= 1 || index !in current.indices) return
        viewModelScope.launch {
            userPreferences.setGeminiModels(current.filterIndexed { i, _ -> i != index })
        }
    }

    fun resetGeminiModels() {
        viewModelScope.launch {
            userPreferences.setGeminiModels(RecognitionSettingsHelper.DEFAULT_GEMINI_MODELS)
            _effects.send(SettingsUiEffect.ShowSnackbar("Gemini 모델 목록을 기본값으로 복원했습니다."))
        }
    }

    fun moveOpenRouterModel(index: Int, delta: Int) {
        val updated = RecognitionSettingsHelper.moveItem(_uiState.value.openRouterModels, index, delta)
        if (updated == _uiState.value.openRouterModels) return
        viewModelScope.launch {
            userPreferences.setOpenRouterModels(updated)
        }
    }

    fun addOpenRouterModel(modelId: String) {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return
        val updated = (_uiState.value.openRouterModels + trimmed).distinct()
        viewModelScope.launch {
            userPreferences.setOpenRouterModels(updated)
            _effects.send(SettingsUiEffect.ShowSnackbar("OpenRouter 모델을 추가했습니다."))
        }
    }

    fun removeOpenRouterModel(index: Int) {
        val current = _uiState.value.openRouterModels
        if (current.size <= 1 || index !in current.indices) return
        viewModelScope.launch {
            userPreferences.setOpenRouterModels(current.filterIndexed { i, _ -> i != index })
        }
    }

    fun resetOpenRouterModels() {
        viewModelScope.launch {
            userPreferences.setOpenRouterModels(RecognitionSettingsHelper.DEFAULT_OPENROUTER_MODELS)
            _effects.send(SettingsUiEffect.ShowSnackbar("OpenRouter 모델 목록을 기본값으로 복원했습니다."))
        }
    }

    fun exportBackup(context: Context, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBackupRunning = true) }
            backupManager.exportToUri(context, uri).fold(
                onSuccess = { counts ->
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "백업 완료: 도서 ${counts.books}권, 기록 ${counts.readingLogs}건"
                        )
                    )
                },
                onFailure = { error ->
                    _effects.send(SettingsUiEffect.ShowSnackbar("백업 실패: ${error.message}"))
                }
            )
            _uiState.update { it.copy(isBackupRunning = false) }
        }
    }

    fun requestRestoreConfirmation(uri: Uri) {
        _uiState.update { it.copy(pendingRestoreUri = uri) }
    }

    fun cancelRestore() {
        _uiState.update { it.copy(pendingRestoreUri = null) }
    }

    fun confirmRestore(context: Context) {
        val uri = _uiState.value.pendingRestoreUri ?: return
        _uiState.update { it.copy(pendingRestoreUri = null, isBackupRunning = true) }
        viewModelScope.launch {
            backupManager.restoreFromUri(context, uri).fold(
                onSuccess = { counts ->
                    _effects.send(
                        SettingsUiEffect.ShowSnackbar(
                            "복원 완료: 도서 ${counts.books}권, 기록 ${counts.readingLogs}건"
                        )
                    )
                },
                onFailure = { error ->
                    _effects.send(SettingsUiEffect.ShowSnackbar("복원 실패 (기존 데이터 유지): ${error.message}"))
                }
            )
            _uiState.update { it.copy(isBackupRunning = false) }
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
