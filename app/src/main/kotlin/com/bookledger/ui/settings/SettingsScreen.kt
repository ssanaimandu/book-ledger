package com.bookledger.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.NetworkCheck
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.ApiKeysConfig
import java.time.LocalDateTime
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
            ApiKeysCard(
                savedKeys = state.apiKeys,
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
}

@Composable
private fun ApiKeysCard(
    savedKeys: ApiKeysConfig,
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
                "여기서 입력한 키는 기기 내부에만 저장되며 재빌드 없이 즉시 적용됩니다.",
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
