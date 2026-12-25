package com.bookledger.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.data.backup.EncryptedBackupArchive
import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.HomeServerConfig
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackup(context, uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.requestRestoreConfirmation(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SettingsUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
            }
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            HomeServerCard(
                savedConfig = state.homeServerConfig,
                isTesting = state.isTestingHomeServer,
                testMessage = state.homeServerTestMessage,
                isBackupRunning = state.isHomeServerBackupRunning,
                onSave = viewModel::saveHomeServerConfig,
                onTestConnection = viewModel::testHomeServerConnection,
                onBackupNow = viewModel::requestHomeServerBackupDialog,
                onRequestRestore = viewModel::requestHomeServerRestoreDialog
            )
        }

        item {
            ApiKeysCard(
                savedKeys = state.apiKeys,
                isHomeServerEnabled = state.homeServerConfig.enabled,
                onSave = viewModel::saveApiKeys
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("표지 인식 엔진 우선순위", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "ISBN 바코드가 없을 때 위에서 아래 순서로 시도합니다. 키가 없는 API는 자동으로 건너뜁니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.engineOrder.forEachIndexed { index, engine ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${index + 1}. ${engine.displayName}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Row {
                                IconButton(
                                    onClick = { viewModel.moveEngine(index, -1) },
                                    enabled = index > 0
                                ) {
                                    Icon(Icons.Outlined.ArrowUpward, contentDescription = "위로 이동")
                                }
                                IconButton(
                                    onClick = { viewModel.moveEngine(index, 1) },
                                    enabled = index < state.engineOrder.lastIndex
                                ) {
                                    Icon(Icons.Outlined.ArrowDownward, contentDescription = "아래로 이동")
                                }
                            }
                        }
                        if (index < state.engineOrder.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }
        }

        item {
            ModelPriorityCard(
                title = "Gemini 모델 우선순위",
                subtitle = "최신 Flash 계열 우선 → Gemma 오픈 모델 후순위 구성을 권장합니다.",
                models = state.geminiModels,
                onMove = viewModel::moveGeminiModel,
                onAdd = viewModel::addGeminiModel,
                onRemove = viewModel::removeGeminiModel,
                onReset = viewModel::resetGeminiModels
            )
        }

        item {
            ModelPriorityCard(
                title = "OpenRouter 모델 우선순위",
                subtitle = "앞 순위 모델 실패(429 등) 시 OpenRouter가 다음 모델로 자동 폴백합니다.",
                models = state.openRouterModels,
                onMove = viewModel::moveOpenRouterModel,
                onAdd = viewModel::addOpenRouterModel,
                onRemove = viewModel::removeOpenRouterModel,
                onReset = viewModel::resetOpenRouterModels
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("도서 API 연결 테스트", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(
                        onClick = viewModel::testBookApi,
                        enabled = !state.isTestingApi
                    ) {
                        if (state.isTestingApi) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("연결 확인")
                    }
                    state.apiTestMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("데이터 백업 및 복원", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "단일 JSON 파일로 내보내거나 복원합니다. 복원 시 기존 데이터가 전체 교체됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val timestamp = LocalDateTime.now()
                                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                exportLauncher.launch("bookledger_backup_$timestamp.json")
                            },
                            enabled = !state.isBackupRunning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("백업 내보내기")
                        }
                        OutlinedButton(
                            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                            enabled = !state.isBackupRunning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("백업 복원")
                        }
                    }
                    if (state.isBackupRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("하루 마감 시각 (새벽 독서 기준)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "예: 3시로 설정하면 새벽 01:20 기록의 기본 독서일이 전날로 제안됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val hours = (0..4).toList()
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        hours.forEachIndexed { index, hour ->
                            SegmentedButton(
                                selected = state.dayCutoffHour == hour,
                                onClick = { viewModel.setDayCutoffHour(hour) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = hours.size)
                            ) {
                                Text("${hour}시")
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("앱 정보", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("버전: ${state.appVersion}", style = MaterialTheme.typography.bodySmall)
                    Text("DB 스키마 버전: v${state.dbSchemaVersion}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (state.pendingRestoreUri != null) {
        AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            title = { Text("백업 복원 확인") },
            text = { Text("복원을 진행하면 현재 저장된 모든 도서와 독서 기록이 백업 파일의 내용으로 덮어씌워집니다. 계속할까요?") },
            confirmButton = {
                Button(onClick = { viewModel.confirmRestore(context) }) {
                    Text("덮어쓰기 복원")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelRestore) {
                    Text("취소")
                }
            }
        )
    }

    if (state.showHomeServerBackupDialog) {
        EncryptedBackupPassphraseDialog(
            onDismiss = viewModel::dismissHomeServerBackupDialog,
            onConfirm = viewModel::confirmHomeServerBackup
        )
    }

    if (state.showHomeServerRestoreDialog) {
        EncryptedRestorePassphraseDialog(
            isLoadingSnapshots = state.isLoadingSnapshots,
            snapshots = state.serverSnapshots,
            selectedFilename = state.selectedSnapshotFilename,
            onSelectSnapshot = viewModel::selectServerSnapshot,
            onDismiss = viewModel::dismissHomeServerRestoreDialog,
            onConfirm = viewModel::confirmHomeServerRestore
        )
    }
}

@Composable
private fun EncryptedBackupPassphraseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    val tooShort = passphrase.isNotEmpty() && passphrase.length < EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH
    val mismatch = confirmPassphrase.isNotEmpty() && passphrase != confirmPassphrase
    val canSubmit = passphrase.length >= EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH && passphrase == confirmPassphrase

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("암호화 전체 백업") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "독서 기록, 모든 설정(API 키·홈서버 설정 포함), 직접 촬영한 표지 이미지를 압축·암호화(.blbak)해 홈서버에 저장합니다. 암호는 기기에 저장되지 않으니 꼭 기억해 두세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("백업 암호 (${EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH}자 이상)") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showPassword) "암호 숨기기" else "암호 보기"
                            )
                        }
                    },
                    isError = tooShort,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPassphrase,
                    onValueChange = { confirmPassphrase = it },
                    label = { Text("백업 암호 확인") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    isError = mismatch,
                    supportingText = if (mismatch) {
                        { Text("암호가 일치하지 않습니다.") }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(passphrase) },
                enabled = canSubmit
            ) {
                Text("암호화 백업")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun EncryptedRestorePassphraseDialog(
    isLoadingSnapshots: Boolean,
    snapshots: List<HomeServerBackupSnapshotDto>,
    selectedFilename: String?,
    onSelectSnapshot: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("홈서버 백업 복원") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "복원할 백업 시점을 선택하고 암호를 입력하세요. 암호가 틀리면 기존 데이터는 변경되지 않습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isLoadingSnapshots) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("백업 목록 불러오는 중...", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (snapshots.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 170.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        snapshots.forEachIndexed { idx, snap ->
                            val ts = Instant.ofEpochSecond(snap.createdAt)
                                .atZone(ZoneId.systemDefault())
                                .format(fmt)
                            val sizeText = if (snap.sizeBytes >= 1048576L) {
                                String.format("%.1fMB", snap.sizeBytes / 1048576.0)
                            } else {
                                "${(snap.sizeBytes / 1024L).coerceAtLeast(1L)}KB"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectSnapshot(snap.filename) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedFilename == snap.filename,
                                    onClick = { onSelectSnapshot(snap.filename) }
                                )
                                Text(
                                    text = buildString {
                                        append("$ts · ${snap.bookCount}권 · $sizeText")
                                        if (idx == 0) append(" (최신)")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("백업 암호") },
                    placeholder = { Text("기존 평문 백업은 빈칸 가능") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showPassword) "암호 숨기기" else "암호 보기"
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(passphrase) }) {
                Text("덮어쓰기 복원")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun HomeServerCard(
    savedConfig: HomeServerConfig,
    isTesting: Boolean,
    testMessage: String?,
    isBackupRunning: Boolean,
    onSave: (HomeServerConfig) -> Unit,
    onTestConnection: (HomeServerConfig) -> Unit,
    onBackupNow: () -> Unit,
    onRequestRestore: () -> Unit
) {
    var enabled by remember(savedConfig.enabled) { mutableStateOf(savedConfig.enabled) }
    var baseUrl by remember(savedConfig.baseUrl) { mutableStateOf(savedConfig.baseUrl) }
    var apiToken by remember(savedConfig.apiToken) { mutableStateOf(savedConfig.apiToken) }
    var fallbackDirect by remember(savedConfig.fallbackToDirectKeys) {
        mutableStateOf(savedConfig.fallbackToDirectKeys)
    }
    var showToken by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val qrPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showQrScanner = true
    }

    val draftConfig = HomeServerConfig(
        enabled = enabled,
        baseUrl = baseUrl,
        apiToken = apiToken,
        fallbackToDirectKeys = fallbackDirect
    )

    if (showQrScanner) {
        QrSetupScannerDialog(
            onDismiss = { showQrScanner = false },
            onScanned = { payload ->
                showQrScanner = false
                enabled = true
                baseUrl = payload.baseUrl
                apiToken = payload.apiToken
                val scannedConfig = HomeServerConfig(
                    enabled = true,
                    baseUrl = payload.baseUrl,
                    apiToken = payload.apiToken,
                    fallbackToDirectKeys = fallbackDirect
                )
                onTestConnection(scannedConfig)
            }
        )
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("홈서버 연동", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
            Text(
                "도서 조회·표지 AI 인식·백업을 홈서버로 처리합니다. 서버 연결 실패 시 즉시 기존 경로 또는 기기 내 OCR로 자동 전환됩니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) showQrScanner = true else qrPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("관리자 QR 스캔으로 자동 입력")
            }

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("서버 주소 (HTTPS)") },
                placeholder = { Text("https://bookledger.tail11f7a2.ts.net") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = apiToken,
                onValueChange = { apiToken = it },
                label = { Text("API 토큰 (BOOKLEDGER_API_TOKEN)") },
                placeholder = { Text("미설정") },
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            imageVector = if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showToken) "토큰 숨기기" else "토큰 보기"
                        )
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "장애 시 앱 직접 API 키로 전환",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = fallbackDirect, onCheckedChange = { fallbackDirect = it })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSave(draftConfig) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("설정 저장")
                }
                OutlinedButton(
                    onClick = { onTestConnection(draftConfig) },
                    enabled = !isTesting && draftConfig.hasValidHttpsUrl,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("연결 테스트")
                }
            }
            testMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            HorizontalDivider()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onBackupNow,
                    enabled = !isBackupRunning && savedConfig.isConfigured,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("즉시 백업")
                }
                OutlinedButton(
                    onClick = onRequestRestore,
                    enabled = !isBackupRunning && savedConfig.isConfigured,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("최신 복원")
                }
            }
            if (isBackupRunning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun ApiKeysCard(
    savedKeys: ApiKeysConfig,
    isHomeServerEnabled: Boolean,
    onSave: (ApiKeysConfig) -> Unit
) {
    var nlKey by remember(savedKeys.nlApiKey) { mutableStateOf(savedKeys.nlApiKey) }
    var geminiKey by remember(savedKeys.geminiApiKey) { mutableStateOf(savedKeys.geminiApiKey) }
    var openRouterKey by remember(savedKeys.openRouterApiKey) { mutableStateOf(savedKeys.openRouterApiKey) }
    var showKeys by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("API 키 설정", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { showKeys = !showKeys }) {
                    Icon(
                        imageVector = if (showKeys) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showKeys) "키 숨기기" else "키 보기"
                    )
                }
            }
            Text(
                if (isHomeServerEnabled) {
                    "홈서버 장애 시 Fallback용 (선택). 기기 내부에만 저장됩니다."
                } else {
                    "여기서 입력한 키는 기기 내부에만 저장되며 재빌드 없이 즉시 적용됩니다."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SecretKeyField(
                value = nlKey,
                onValueChange = { nlKey = it },
                label = "국립중앙도서관 API 키",
                showKeys = showKeys
            )
            SecretKeyField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = "Google AI Studio (Gemini) API 키",
                showKeys = showKeys
            )
            SecretKeyField(
                value = openRouterKey,
                onValueChange = { openRouterKey = it },
                label = "OpenRouter API 키",
                showKeys = showKeys
            )

            Button(
                onClick = {
                    onSave(
                        ApiKeysConfig(
                            nlApiKey = nlKey,
                            geminiApiKey = geminiKey,
                            openRouterApiKey = openRouterKey
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("API 키 저장")
            }
        }
    }
}

@Composable
private fun SecretKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    showKeys: Boolean
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text("미설정") },
        visualTransformation = if (showKeys) VisualTransformation.None else PasswordVisualTransformation(),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ModelPriorityCard(
    title: String,
    subtitle: String,
    models: List<String>,
    onMove: (Int, Int) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (Int) -> Unit,
    onReset: () -> Unit
) {
    var newModel by remember { mutableStateOf("") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onReset) {
                    Text("기본값")
                }
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            models.forEachIndexed { index, model ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}. $model",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { onMove(index, -1) },
                        enabled = index > 0
                    ) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "위로 이동", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { onMove(index, 1) },
                        enabled = index < models.lastIndex
                    ) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "아래로 이동", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { onRemove(index) },
                        enabled = models.size > 1
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = "모델 삭제", modifier = Modifier.size(18.dp))
                    }
                }
                if (index < models.lastIndex) {
                    HorizontalDivider()
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newModel,
                    onValueChange = { newModel = it },
                    label = { Text("모델 ID 추가") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        onAdd(newModel)
                        newModel = ""
                    },
                    enabled = newModel.isNotBlank()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "추가")
                }
            }
        }
    }
}
