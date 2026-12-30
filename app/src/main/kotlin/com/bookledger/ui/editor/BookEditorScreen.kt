package com.bookledger.ui.editor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.BookTagHelper
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.SessionStatus
import java.time.Instant
import java.time.ZoneOffset
import com.bookledger.ui.components.BookCoverImage
import com.bookledger.ui.components.ExpressiveMorphingChip
import com.bookledger.ui.components.HalfStarRatingBar
import com.bookledger.ui.components.PageNumberOcr
import com.bookledger.ui.components.PhotoEditorDialog
import com.bookledger.ui.components.TempCaptureFile
import com.bookledger.ui.components.displayLabel
import com.bookledger.ui.scanner.ImageResizeUtil
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookEditorScreen(
    viewModel: BookEditorViewModel,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    onOpenExisting: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var duplicateDialog by remember { mutableStateOf<BookEditorUiEffect.DuplicateFound?>(null) }
    var isScanningTotalPages by remember { mutableStateOf(false) }
    var pendingCapture by remember { mutableStateOf<TempCaptureFile?>(null) }
    var pendingCoverCapture by remember { mutableStateOf<TempCaptureFile?>(null) }
    var showCoverOptionsDialog by remember { mutableStateOf(false) }
    var editingCoverBytes by remember { mutableStateOf<ByteArray?>(null) }

    val takeCoverPhoto = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capture = pendingCoverCapture
        pendingCoverCapture = null
        if (!success || capture == null) {
            capture?.file?.delete()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val bytes = ImageResizeUtil.loadAndCompressJpeg(context, capture.uri)
            capture.file.delete()
            if (bytes != null) {
                editingCoverBytes = bytes
            }
        }
    }

    val pickCoverFromGallery = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = ImageResizeUtil.loadAndCompressJpeg(context, uri)
                if (bytes != null) {
                    editingCoverBytes = bytes
                }
            }
        }
    }

    editingCoverBytes?.let { rawCover ->
        PhotoEditorDialog(
            imageBytes = rawCover,
            title = "책 표지 편집",
            enableHighlighter = false,
            initialBookAspect = true,
            onDismiss = { editingCoverBytes = null },
            onConfirm = { edited ->
                editingCoverBytes = null
                viewModel.setCustomCover(edited)
                scope.launch {
                    snackbarHostState.showSnackbar("표지 이미지를 변경했습니다.")
                }
            }
        )
    }

    val launchCoverCamera = {
        val capture = PageNumberOcr.createTempCaptureFile(context)
        pendingCoverCapture = capture
        takeCoverPhoto.launch(capture.uri)
    }

    val coverCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCoverCamera()
    }

    val takeTotalPagePhoto = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capture = pendingCapture
        pendingCapture = null
        if (!success || capture == null) {
            capture?.file?.delete()
            return@rememberLauncherForActivityResult
        }
        isScanningTotalPages = true
        scope.launch {
            val found = PageNumberOcr.recognizePageNumbers(
                context = context,
                capture = capture,
                currentPage = 0,
                totalPages = 0
            )
            isScanningTotalPages = false
            if (found.isNotEmpty()) {
                val maxPage = found.maxOrNull() ?: found.first()
                viewModel.onFieldChange { it.copy(totalPages = maxPage.toString()) }
                snackbarHostState.showSnackbar("총 페이지 ${maxPage}p를 인식했습니다.")
            } else {
                snackbarHostState.showSnackbar("페이지 번호를 찾지 못했습니다. 직접 입력해 주세요.")
            }
        }
    }

    val launchTotalPageCamera = {
        val capture = PageNumberOcr.createTempCaptureFile(context)
        pendingCapture = capture
        takeTotalPagePhoto.launch(capture.uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchTotalPageCamera()
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is BookEditorUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is BookEditorUiEffect.Saved -> onSaved(effect.bookId)
                is BookEditorUiEffect.DuplicateFound -> duplicateDialog = effect
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(if (state.isEditing) "도서 정보 수정" else "도서 등록") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로")
                    }
                },
                actions = {
                    TextButton(
                        onClick = viewModel::save,
                        enabled = !state.isSaving
                    ) {
                        Text("저장")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(76.dp)
                        .height(110.dp)
                        .clickable { showCoverOptionsDialog = true }
                ) {
                    BookCoverImage(
                        coverUrl = state.coverUrl,
                        coverLocalPath = state.coverLocalPath,
                        previewBytes = state.customCoverBytes,
                        contentDescription = state.title,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoCamera,
                            contentDescription = "표지 변경",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = state.isbnInput,
                        onValueChange = { v -> viewModel.onFieldChange { it.copy(isbnInput = v) } },
                        label = { Text("ISBN-10 / ISBN-13 (선택)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { viewModel.lookupByIsbn() },
                        enabled = !state.isLookingUp && state.isbnInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.isLookingUp) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("ISBN 도서 정보 조회")
                    }
                }
            }

            state.errorMessage?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            OutlinedTextField(
                value = state.title,
                onValueChange = { v -> viewModel.onFieldChange { it.copy(title = v) } },
                label = { Text("제목 *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = state.author,
                onValueChange = { v -> viewModel.onFieldChange { it.copy(author = v) } },
                label = { Text("저자 *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.publisher,
                    onValueChange = { v -> viewModel.onFieldChange { it.copy(publisher = v) } },
                    label = { Text("출판사") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = state.pubYear,
                    onValueChange = { v -> viewModel.onFieldChange { it.copy(pubYear = v.filter { c -> c.isDigit() }.take(4)) } },
                    label = { Text("출간 연도") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.width(120.dp)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.categoryL1,
                    onValueChange = { v -> viewModel.onFieldChange { it.copy(categoryL1 = v) } },
                    label = { Text("대분류") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = state.totalPages,
                    onValueChange = { v -> viewModel.onFieldChange { it.copy(totalPages = v.filter { c -> c.isDigit() }) } },
                    label = { Text("총 페이지") },
                    trailingIcon = {
                        if (isScanningTotalPages) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            IconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) launchTotalPageCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            ) {
                                Icon(Icons.Outlined.PhotoCamera, contentDescription = "마지막 페이지 촬영 인식")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.width(156.dp)
                )
            }

            if (!state.isEditing) {
                Text("초기 상태", style = MaterialTheme.typography.titleSmall)
                val initialOptions = listOf(SessionStatus.WISH, SessionStatus.READING, SessionStatus.DONE)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    initialOptions.forEachIndexed { index, status ->
                        SegmentedButton(
                            selected = state.initialStatus == status,
                            onClick = { viewModel.onFieldChange { it.copy(initialStatus = status) } },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = initialOptions.size)
                        ) {
                            Text(status.displayLabel())
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            var customTagInput by remember { mutableStateOf("") }
            var showDueDatePicker by remember { mutableStateOf(false) }

            Text("소장 형태", style = MaterialTheme.typography.titleSmall)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OwnershipType.entries.forEach { ownership ->
                    ExpressiveMorphingChip(
                        selected = state.ownershipType == ownership,
                        label = ownership.displayName,
                        onClick = { viewModel.onFieldChange { it.copy(ownershipType = ownership) } }
                    )
                }
            }
            if (state.ownershipType == OwnershipType.LENT_OUT) {
                OutlinedTextField(
                    value = state.lentTo,
                    onValueChange = { v -> viewModel.onFieldChange { it.copy(lentTo = v.take(40)) } },
                    label = { Text("대여자 메모 (선택)") },
                    placeholder = { Text("예: 철수에게 빌려줌") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = state.shelfName,
                onValueChange = { v -> viewModel.onFieldChange { it.copy(shelfName = v.take(30)) } },
                label = { Text("커스텀 책장 / 컬렉션 (선택)") },
                placeholder = { Text("예: 인생책, 올해 필독서") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("내 평가 (드래그/탭 · 반 개 단위)", style = MaterialTheme.typography.titleSmall)
            HalfStarRatingBar(
                rating = state.rating,
                onRatingChange = { r -> viewModel.onFieldChange { it.copy(rating = r) } }
            )

            Text("태그", style = MaterialTheme.typography.titleSmall)
            val displayTags = (BookTagHelper.PRESET_TAGS + state.tags).distinct()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                displayTags.forEach { tag ->
                    FilterChip(
                        selected = tag in state.tags,
                        onClick = { viewModel.toggleTag(tag) },
                        label = { Text("#$tag") }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = customTagInput,
                    onValueChange = { customTagInput = it },
                    label = { Text("커스텀 태그 추가") },
                    placeholder = { Text("예: 북클럽") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        viewModel.addTag(customTagInput)
                        customTagInput = ""
                    },
                    enabled = customTagInput.isNotBlank()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "태그 추가")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showDueDatePicker = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.dueDate.isNotBlank()) "반납 예정일: ${state.dueDate}" else "도서관 반납 예정일 설정 (선택)")
                }
                if (state.dueDate.isNotBlank()) {
                    IconButton(onClick = { viewModel.setDueDate(null) }) {
                        Icon(Icons.Outlined.Clear, contentDescription = "반납 예정일 삭제")
                    }
                }
            }

            if (showDueDatePicker) {
                val pickerState = rememberDatePickerState()
                DatePickerDialog(
                    onDismissRequest = { showDueDatePicker = false },
                    confirmButton = {
                        TextButton(onClick = {
                            pickerState.selectedDateMillis?.let { millis ->
                                val dateStr = Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate()
                                    .toString()
                                viewModel.setDueDate(dateStr)
                            }
                            showDueDatePicker = false
                        }) { Text("선택") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDueDatePicker = false }) { Text("취소") }
                    }
                ) {
                    DatePicker(state = pickerState)
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("구매 / 열람 링크", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = viewModel::addLinkRow) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("링크 추가")
                }
            }
            state.links.forEachIndexed { index, link ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RadioButton(
                        selected = link.isPrimary,
                        onClick = { viewModel.setPrimaryLink(index) }
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = link.label,
                            onValueChange = { label -> viewModel.updateLink(index, label, link.url) },
                            label = { Text("이름 (예: 알라딘)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = link.url,
                            onValueChange = { url -> viewModel.updateLink(index, link.label, url) },
                            label = { Text("URL (https://...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(onClick = { viewModel.removeLink(index) }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "링크 삭제")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = viewModel::save,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.isEditing) "수정 저장" else "서재에 등록")
            }
        }
    }

    if (showCoverOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showCoverOptionsDialog = false },
            title = { Text("표지 이미지 변경") },
            text = { Text("표지를 직접 촬영하거나 갤러리에서 선택할 수 있습니다.") },
            confirmButton = {
                Button(onClick = {
                    showCoverOptionsDialog = false
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) launchCoverCamera() else coverCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }) { Text("카메라 촬영") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        showCoverOptionsDialog = false
                        pickCoverFromGallery.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) { Text("갤러리") }
                    if (state.coverUrl != null || state.coverLocalPath != null || state.customCoverBytes != null) {
                        TextButton(onClick = {
                            showCoverOptionsDialog = false
                            viewModel.clearCover()
                        }) { Text("표지 제거") }
                    }
                }
            }
        )
    }

    duplicateDialog?.let { dup ->
        AlertDialog(
            onDismissRequest = { duplicateDialog = null },
            title = { Text("이미 등록된 도서") },
            text = { Text("'${dup.title}' 도서가 이미 서재에 있습니다. 기존 기록을 열까요?") },
            confirmButton = {
                Button(onClick = {
                    duplicateDialog = null
                    onOpenExisting(dup.bookId)
                }) {
                    Text("기존 기록 열기")
                }
            },
            dismissButton = {
                TextButton(onClick = { duplicateDialog = null }) {
                    Text("닫기")
                }
            }
        )
    }
}
