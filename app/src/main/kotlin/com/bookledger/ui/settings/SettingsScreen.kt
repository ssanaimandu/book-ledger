package com.bookledger.ui.settings

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.SystemUpdate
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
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
import com.bookledger.data.backup.BackupDestination
import com.bookledger.data.backup.EncryptedBackupArchive
import com.bookledger.data.remote.homeserver.HomeServerBackupSnapshotDto
import com.bookledger.data.remote.update.AppUpdateInfo
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.DueDateAlarmSettings
import com.bookledger.domain.model.HomeServerConfig
import com.bookledger.ui.components.ExpressiveSurfaceCard
import com.bookledger.ui.theme.AppThemeStyle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var activeOpenDestination by remember { mutableStateOf(BackupDestination.LOCAL) }

    val createBackupDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            val pending = viewModel.consumePendingBackupExport() ?: return@rememberLauncherForActivityResult
            coroutineScope.launch {
                BackupDocumentHelper.writeBytesToUri(context, uri, pending.pkg.bytes).fold(
                    onSuccess = {
                        val savedName = BackupDocumentHelper.resolveDisplayName(context, uri)
                        viewModel.onBackupDocumentExportSuccess(
                            destination = pending.destination,
                            filename = savedName,
                            bookCount = pending.pkg.bookCount
                        )
                    },
                    onFailure = { error ->
                        viewModel.onBackupDocumentExportFailure(
                            destination = pending.destination,
                            message = error.message ?: "파일 저장 중 오류가 발생했습니다."
                        )
                    }
                )
            }
        } else {
            viewModel.onBackupDocumentExportCancelled()
        }
    }

    val openBackupDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            val destination = activeOpenDestination
            coroutineScope.launch {
                BackupDocumentHelper.readBytesFromUri(context, uri).fold(
                    onSuccess = { bytes ->
                        val filename = BackupDocumentHelper.resolveDisplayName(context, uri)
                        viewModel.onRestoreDocumentLoaded(
                            destination = destination,
                            filename = filename,
                            bytes = bytes
                        )
                    },
                    onFailure = { error ->
                        viewModel.onRestoreDocumentLoadFailure(
                            destination = destination,
                            message = error.message ?: "파일을 읽을 수 없습니다."
                        )
                    }
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SettingsUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is SettingsUiEffect.LaunchCreateBackupDocument -> {
                    try {
                        createBackupDocLauncher.launch(
                            BackupDocumentHelper.createBackupDocumentIntent(
                                destination = effect.destination,
                                suggestedFilename = effect.suggestedFilename
                            )
                        )
                    } catch (_: ActivityNotFoundException) {
                        viewModel.onBackupDocumentExportFailure(
                            destination = effect.destination,
                            message = "파일 저장 앱을 찾을 수 없습니다."
                        )
                    }
                }
                is SettingsUiEffect.LaunchOpenBackupDocument -> {
                    activeOpenDestination = effect.destination
                    try {
                        openBackupDocLauncher.launch(
                            BackupDocumentHelper.openBackupDocumentIntent(effect.destination)
                        )
                    } catch (_: ActivityNotFoundException) {
                        viewModel.onRestoreDocumentLoadFailure(
                            destination = effect.destination,
                            message = "파일 선택 앱을 찾을 수 없습니다."
                        )
                    }
                }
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
                isSigningInWithGoogle = state.isSigningInWithGoogle,
                testMessage = state.homeServerTestMessage,
                isBackupRunning = state.isHomeServerBackupRunning,
                onSave = viewModel::saveHomeServerConfig,
                onTestConnection = viewModel::testHomeServerConnection,
                onGoogleSignIn = viewModel::signInWithGoogleIdToken,
                onGoogleSignInError = viewModel::onGoogleSignInError,
                onBackupNow = viewModel::requestBackupDestinationPicker,
                onRequestRestore = viewModel::requestRestoreDestinationPicker
            )
        }

        item {
            ApiKeysCard(
                savedKeys = state.apiKeys,
                isTestingApi = state.isTestingApi,
                apiTestMessage = state.apiTestMessage,
                onSave = viewModel::saveApiKeys,
                onTestApi = viewModel::testBookApi
            )
        }

        item {
            ThemePickerCard(
                selectedStyle = state.appThemeStyle,
                onSelect = viewModel::setAppThemeStyle
            )
        }

        item {
            DueDateAlarmCard(
                settings = state.dueDateAlarmSettings,
                onUpdate = viewModel::updateDueDateAlarmSettings
            )
        }

        item {
            ExpressiveSurfaceCard(modifier = Modifier.fillMaxWidth()) {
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

        item {
            ExpressiveSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text("앱 정보 및 업데이트", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("현재 버전: v${state.appVersion}", style = MaterialTheme.typography.bodySmall)
                Text("DB 스키마 버전: v${state.dbSchemaVersion}", style = MaterialTheme.typography.bodySmall)
                state.appUpdateMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                OutlinedButton(
                    onClick = viewModel::checkForAppUpdate,
                    enabled = !state.isCheckingUpdate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isCheckingUpdate) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("새 버전 확인 (GitHub Releases)")
                }
            }
        }
    }

    state.backupDestinationPickerAction?.let { action ->
        BackupDestinationPickerDialog(
            action = action,
            destinations = state.availableBackupDestinations,
            onDismiss = viewModel::dismissBackupDestinationPicker,
            onSelect = viewModel::selectBackupDestination
        )
    }

    if (state.showHomeServerBackupDialog) {
        EncryptedBackupPassphraseDialog(
            destination = state.activeBackupDestination,
            onDismiss = viewModel::dismissHomeServerBackupDialog,
            onConfirm = viewModel::confirmEncryptedBackup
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

    state.pendingDocumentRestore?.let { pending ->
        DocumentRestorePassphraseDialog(
            pending = pending,
            onDismiss = viewModel::dismissDocumentRestoreDialog,
            onConfirm = viewModel::confirmDocumentRestore
        )
    }

    state.pendingGoogleRegistration?.let { pending ->
        GoogleRegistrationRequestDialog(
            pending = pending,
            isSubmitting = state.isSubmittingRegistration,
            onDismiss = viewModel::dismissGoogleRegistrationDialog,
            onSubmit = viewModel::submitGoogleRegistration
        )
    }

    state.availableAppUpdate?.let { update ->
        AppUpdateAvailableDialog(
            info = update,
            onDismiss = viewModel::dismissAppUpdateDialog,
            onOpenDownload = { url ->
                viewModel.dismissAppUpdateDialog()
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        )
    }
}

@Composable
private fun AppUpdateAvailableDialog(
    info: AppUpdateInfo,
    onDismiss: () -> Unit,
    onOpenDownload: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("새 버전 업데이트 (v${info.latestVersion})") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "현재 버전: v${info.currentVersion} → 최신 버전: v${info.latestVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (info.releaseNotes.isNotBlank()) {
                    Text(
                        text = info.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onOpenDownload(info.downloadUrl) }) {
                Text("APK 다운로드")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("나중에")
            }
        }
    )
}

@Composable
private fun GoogleRegistrationRequestDialog(
    pending: PendingGoogleRegistration,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit
) {
    var displayName by remember(pending.email) { mutableStateOf(pending.suggestedName) }
    var note by remember(pending.email) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = { Text(if (pending.isReapply) "홈서버 가입 재신청" else "홈서버 가입 신청") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (pending.isReapply) {
                        "이전 가입 요청이 거절된 Google 계정입니다. 정보를 확인한 뒤 다시 신청할 수 있습니다."
                    } else {
                        "아직 홈서버에 등록되지 않은 Google 계정입니다. 가입 신청을 보내면 관리자 승인 후 다시 Google 로그인하여 바로 이용할 수 있습니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (pending.email.isNotBlank()) {
                    Text(
                        "계정: ${pending.email}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(60) },
                    label = { Text("표시 이름") },
                    placeholder = { Text("예: 엄마, 철수") },
                    singleLine = true,
                    enabled = !isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(200) },
                    label = { Text("요청 메모 (선택)") },
                    placeholder = { Text("예: 엄마 폰입니다") },
                    singleLine = true,
                    enabled = !isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(displayName, note) },
                enabled = !isSubmitting && displayName.isNotBlank()
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text("가입 신청 보내기")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun BackupDestinationPickerDialog(
    action: BackupActionType,
    destinations: List<BackupDestination>,
    onDismiss: () -> Unit,
    onSelect: (BackupDestination) -> Unit
) {
    val isBackup = action == BackupActionType.BACKUP
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isBackup) "백업 장소 선택" else "복원 장소 선택") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (isBackup) {
                        "암호화 백업(.blbak)을 저장할 위치를 선택하세요."
                    } else {
                        "암호화 백업(.blbak)을 불러올 위치를 선택하세요."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                destinations.forEach { destination ->
                    val icon = when (destination) {
                        BackupDestination.SERVER -> Icons.Outlined.Dns
                        BackupDestination.LOCAL -> Icons.Outlined.PhoneAndroid
                        BackupDestination.CLOUD -> Icons.Outlined.Cloud
                    }
                    val desc = if (isBackup) destination.backupDescription else destination.restoreDescription
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(destination) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = destination.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun DocumentRestorePassphraseDialog(
    pending: PendingDocumentRestore,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${pending.destination.displayName} 백업 복원") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "선택한 파일: ${pending.filename}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "백업 암호를 입력하세요. 암호가 틀리면 기존 데이터는 변경되지 않습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
private fun EncryptedBackupPassphraseDialog(
    destination: BackupDestination,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    val tooShort = passphrase.isNotEmpty() && passphrase.length < EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH
    val mismatch = confirmPassphrase.isNotEmpty() && passphrase != confirmPassphrase
    val canSubmit = passphrase.length >= EncryptedBackupArchive.MIN_PASSPHRASE_LENGTH && passphrase == confirmPassphrase

    val description = when (destination) {
        BackupDestination.SERVER ->
            "독서 기록, 모든 설정(API 키·홈서버 설정 포함), 직접 촬영한 표지 이미지를 압축·암호화(.blbak)해 홈서버에 저장합니다. 암호는 기기에 저장되지 않으니 꼭 기억해 두세요."
        BackupDestination.LOCAL ->
            "독서 기록, 모든 설정, 직접 촬영한 표지 이미지를 압축·암호화(.blbak)해 기기 로컬 저장소에 저장합니다. 암호는 기기에 저장되지 않으니 꼭 기억해 두세요."
        BackupDestination.CLOUD ->
            "독서 기록, 모든 설정, 직접 촬영한 표지 이미지를 압축·암호화(.blbak)합니다. 다음 화면에서 Google Drive·OneDrive 등 클라우드 드라이브를 선택해 저장하세요. 암호는 기기에 저장되지 않으니 꼭 기억해 두세요."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${destination.displayName} 암호화 백업") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    description,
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
    isSigningInWithGoogle: Boolean,
    testMessage: String?,
    isBackupRunning: Boolean,
    onSave: (HomeServerConfig) -> Unit,
    onTestConnection: (HomeServerConfig) -> Unit,
    onGoogleSignIn: (String, String) -> Unit,
    onGoogleSignInError: (String) -> Unit,
    onBackupNow: () -> Unit,
    onRequestRestore: () -> Unit
) {
    var enabled by remember(savedConfig.enabled) { mutableStateOf(savedConfig.enabled) }
    var baseUrl by remember(savedConfig.baseUrl) { mutableStateOf(savedConfig.baseUrl) }
    var apiToken by remember(savedConfig.apiToken) { mutableStateOf(savedConfig.apiToken) }
    var showToken by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var isLaunchingGoogle by remember { mutableStateOf(false) }
    val effectiveBaseUrl = baseUrl.trim().ifBlank { HomeServerConfig.DEFAULT_BASE_URL }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val qrPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) showQrScanner = true
    }

    val draftConfig = HomeServerConfig(
        enabled = enabled,
        baseUrl = baseUrl,
        apiToken = apiToken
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
                    apiToken = payload.apiToken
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
                "도서 조회·표지 AI 인식·백업을 홈서버로 처리합니다. 미연동 또는 연결 실패 시 표지 인식은 온디바이스 ML(OCR)만 동작하며, 도서 조회는 동기화된 국립중앙도서관 API 키를 사용합니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = {
                    isLaunchingGoogle = true
                    coroutineScope.launch {
                        val result = GoogleSignInHelper.requestIdToken(context)
                        isLaunchingGoogle = false
                        when (result) {
                            is GoogleSignInResult.Success -> onGoogleSignIn(effectiveBaseUrl, result.idToken)
                            GoogleSignInResult.Cancelled -> Unit
                            is GoogleSignInResult.Error -> onGoogleSignInError(result.message)
                        }
                    }
                },
                enabled = !isLaunchingGoogle && !isSigningInWithGoogle,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isLaunchingGoogle || isSigningInWithGoogle) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(Icons.Outlined.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Google 계정으로 홈서버 연동")
            }

            if (testMessage != null) {
                Text(testMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (savedConfig.isConfigured) {
                Text(
                    "홈서버 연동됨 (${savedConfig.normalizedBaseUrl})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvanced = !showAdvanced }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "직접 설정 (서버 주소 · API 토큰 · QR)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (showAdvanced) "접기" else "펼치기",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (showAdvanced) {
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
                    placeholder = { Text(HomeServerConfig.DEFAULT_BASE_URL) },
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
            }

            HorizontalDivider()

            Text(
                text = if (savedConfig.isConfigured) {
                    "암호화 백업(.blbak): 홈서버 · 로컬 저장소 · 클라우드 드라이브 지원"
                } else {
                    "암호화 백업(.blbak): 로컬 저장소 · 클라우드 드라이브 지원"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onBackupNow,
                    enabled = !isBackupRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("암호화 백업")
                }
                OutlinedButton(
                    onClick = onRequestRestore,
                    enabled = !isBackupRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("백업 복원")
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
    isTestingApi: Boolean,
    apiTestMessage: String?,
    onSave: (ApiKeysConfig) -> Unit,
    onTestApi: () -> Unit
) {
    var nlKey by remember(savedKeys.nlApiKey) { mutableStateOf(savedKeys.nlApiKey) }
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
                Text("국립중앙도서관 API 키", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { showKeys = !showKeys }) {
                    Icon(
                        imageVector = if (showKeys) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showKeys) "키 숨기기" else "키 보기"
                    )
                }
            }
            Text(
                "홈서버 연동 시 서버에서 자동 전달됩니다. 오프라인/장애 시 도서 조회용이며, 홈서버 미사용 시 직접 입력할 수 있습니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SecretKeyField(
                value = nlKey,
                onValueChange = { nlKey = it },
                label = "국립중앙도서관 API 키",
                showKeys = showKeys
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSave(ApiKeysConfig(nlApiKey = nlKey)) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("API 키 저장")
                }
                OutlinedButton(
                    onClick = onTestApi,
                    enabled = !isTestingApi,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isTestingApi) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("연결 확인")
                }
            }
            apiTestMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun ThemePickerCard(
    selectedStyle: AppThemeStyle,
    onSelect: (AppThemeStyle) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("앱 테마 선택 (${AppThemeStyle.entries.size}종)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "선택한 테마가 앱 전체에 즉시 적용됩니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AppThemeStyle.entries.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { style ->
                        val isSelected = style == selectedStyle
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSelect(style) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    style.previewColors.forEach { color ->
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                                .border(0.8.dp, Color.Gray.copy(alpha = 0.4f), CircleShape)
                                        )
                                    }
                                }
                                Text(
                                    text = "${style.code} · ${style.displayName}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DueDateAlarmCard(
    settings: DueDateAlarmSettings,
    onUpdate: (DueDateAlarmSettings) -> Unit
) {
    val context = LocalContext.current
    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onUpdate(settings.copy(enabled = granted))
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
                Text("도서관 반납일 알림", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            onUpdate(settings.copy(enabled = enable))
                        }
                    }
                )
            }
            Text(
                "도서관 반납일이 설정된 도서에 대해 지정한 시점에 알림을 보냅니다. (기본값: 전날 12시)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("알림 시점", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val dayOptions = listOf(0, 1, 2, 3, 7)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                dayOptions.forEachIndexed { index, days ->
                    SegmentedButton(
                        selected = settings.daysBefore == days,
                        onClick = { onUpdate(settings.copy(daysBefore = days)) },
                        enabled = settings.enabled,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = dayOptions.size)
                    ) {
                        Text(if (days == 0) "당일" else "${days}일전", maxLines = 1)
                    }
                }
            }

            Text("알림 시각", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val hourOptions = listOf(9, 12, 18, 20)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                hourOptions.forEachIndexed { index, hour ->
                    SegmentedButton(
                        selected = settings.hour == hour,
                        onClick = { onUpdate(settings.copy(hour = hour)) },
                        enabled = settings.enabled,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = hourOptions.size)
                    ) {
                        Text("${hour}시", maxLines = 1)
                    }
                }
            }
        }
    }
}
