package com.bookledger.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.bookledger.domain.model.EntryMode
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickLogBottomSheet(
    bookTitle: String,
    currentPage: Int,
    totalPages: Int,
    defaultDate: LocalDate,
    initialMode: EntryMode = EntryMode.CHECKPOINT,
    initialValue: String = "",
    errorMessage: String? = null,
    confirmLabel: String = "저장",
    onDismiss: () -> Unit,
    onSubmit: (mode: EntryMode, value: Int, readDate: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(initialMode) }
    var inputText by remember { mutableStateOf(initialValue) }
    var selectedDate by remember { mutableStateOf(defaultDate) }
    var showDatePicker by remember { mutableStateOf(false) }

    var isScanningPage by remember { mutableStateOf(false) }
    var ocrCandidates by remember { mutableStateOf<List<Int>>(emptyList()) }
    var ocrMessage by remember { mutableStateOf<String?>(null) }
    var pendingCapture by remember { mutableStateOf<TempCaptureFile?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capture = pendingCapture
        pendingCapture = null
        if (!success || capture == null) {
            capture?.file?.delete()
            return@rememberLauncherForActivityResult
        }
        isScanningPage = true
        ocrMessage = null
        scope.launch {
            val found = PageNumberOcr.recognizePageNumbers(
                context = context,
                capture = capture,
                currentPage = currentPage,
                totalPages = totalPages
            )
            isScanningPage = false
            ocrCandidates = found
            if (found.isNotEmpty()) {
                inputText = found.first().toString()
                ocrMessage = "페이지 번호를 인식했습니다. 다르면 아래 후보나 직접 수정하세요."
            } else {
                ocrMessage = "페이지 번호를 찾지 못했습니다. 숫자 부분이 잘 보이게 찍거나 직접 입력하세요."
            }
        }
    }

    val launchCamera = {
        val capture = PageNumberOcr.createTempCaptureFile(context)
        pendingCapture = capture
        takePictureLauncher.launch(capture.uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            ocrMessage = "카메라 권한이 거부되었습니다. 숫자를 직접 입력해 주세요."
        }
    }

    val parsedValue = inputText.toIntOrNull()
    val previewDelta = when {
        parsedValue == null || parsedValue <= 0 -> null
        mode == EntryMode.DELTA -> parsedValue
        else -> parsedValue - currentPage
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = bookTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = if (totalPages > 0) "현재 $currentPage / ${totalPages}p" else "현재 ${currentPage}p / 미지정",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = mode == EntryMode.CHECKPOINT,
                    onClick = {
                        mode = EntryMode.CHECKPOINT
                        ocrCandidates = emptyList()
                        ocrMessage = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                ) {
                    Text("현재 페이지")
                }
                SegmentedButton(
                    selected = mode == EntryMode.DELTA,
                    onClick = {
                        mode = EntryMode.DELTA
                        ocrCandidates = emptyList()
                        ocrMessage = null
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                ) {
                    Text("읽은 쪽수 (+p)")
                }
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { raw ->
                    inputText = raw.filter { it.isDigit() }
                    ocrMessage = null
                },
                label = {
                    Text(if (mode == EntryMode.CHECKPOINT) "현재 펼친 페이지 번호" else "이번에 읽은 쪽수")
                },
                trailingIcon = if (mode == EntryMode.CHECKPOINT) {
                    {
                        if (isScanningPage) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            IconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            ) {
                                Icon(Icons.Outlined.PhotoCamera, contentDescription = "카메라로 페이지 번호 인식")
                            }
                        }
                    }
                } else null,
                supportingText = {
                    when {
                        errorMessage != null -> Text(errorMessage, color = MaterialTheme.colorScheme.error)
                        ocrMessage != null -> Text(ocrMessage!!)
                        previewDelta != null && mode == EntryMode.CHECKPOINT && previewDelta > 0 ->
                            Text("이번 기록: +${previewDelta}p")
                        previewDelta != null && mode == EntryMode.CHECKPOINT && previewDelta <= 0 ->
                            Text("직전 페이지($currentPage)보다 큰 값을 입력하세요.", color = MaterialTheme.colorScheme.error)
                        previewDelta != null && mode == EntryMode.DELTA ->
                            Text("통계에 +${previewDelta}p 합산 (책갈피 페이지 유지)")
                    }
                },
                isError = errorMessage != null || (mode == EntryMode.CHECKPOINT && previewDelta != null && previewDelta <= 0),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Quick OCR candidate chips (e.g., spread pages 142, 143)
            if (ocrCandidates.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("인식 후보:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ocrCandidates.forEach { num ->
                        AssistChip(
                            onClick = { inputText = num.toString() },
                            label = { Text("${num}p") }
                        )
                    }
                }
            }

            // Quick increment chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(5, 10, 20, 50).forEach { step ->
                    AssistChip(
                        onClick = {
                            val base = if (mode == EntryMode.CHECKPOINT) {
                                inputText.toIntOrNull()?.takeIf { it > 0 } ?: currentPage
                            } else {
                                inputText.toIntOrNull()?.takeIf { it > 0 } ?: 0
                            }
                            inputText = (base + step).toString()
                            ocrMessage = null
                        },
                        label = { Text("+${step}p") }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CalendarToday, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE))
                }
                Button(
                    onClick = {
                        val value = parsedValue ?: return@Button
                        onSubmit(mode, value, selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE))
                    },
                    enabled = parsedValue != null && parsedValue > 0 && !isScanningPage,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(confirmLabel)
                }
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            selectedDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("선택")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("취소")
                }
            }
        ) {
            DatePicker(state = state)
        }
    }
}
