package com.bookledger.ui.scanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.SessionStatus
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScannerScreen(
    viewModel: ScannerViewModel,
    onClose: () -> Unit,
    onManualEntry: (String?) -> Unit,
    onOpenDetail: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    var isCapturing by remember { mutableStateOf(false) }

    lateinit var analyzer: BarcodeAnalyzer
    analyzer = remember {
        BarcodeAnalyzer(
            onIsbnCandidate = { isbn ->
                viewModel.onIsbnCandidate(isbn) { analyzer.isPaused.set(true) }
            }
        )
    }
    val executor = remember { Executors.newSingleThreadExecutor() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            analyzer.isPaused.set(true)
            scope.launch {
                val jpegBytes = ImageResizeUtil.loadAndCompressJpeg(context, uri)
                if (jpegBytes != null) {
                    val isbnFromPhoto = ImageResizeUtil.detectIsbnInJpeg(jpegBytes)
                    viewModel.onCoverImageCaptured(isbnFromPhoto, jpegBytes)
                } else {
                    viewModel.resetToScanning()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.onPermissionResult(true)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(state.scanState, isCapturing) {
        val shouldPause = isCapturing ||
            (state.scanState !is ScanState.Scanning && state.scanState !is ScanState.Stabilizing)
        analyzer.isPaused.set(shouldPause)
    }

    LaunchedEffect(state.isTorchOn, cameraRef) {
        cameraRef?.cameraControl?.enableTorch(state.isTorchOn)
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ScannerUiEffect.TriggerHaptic -> haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                is ScannerUiEffect.NavigateToEditor -> onManualEntry(effect.isbn13)
                is ScannerUiEffect.NavigateToDetail -> onOpenDetail(effect.bookId)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            analyzer.close()
            executor.shutdown()
        }
    }

    val canCapture = state.hasCameraPermission &&
        !isCapturing &&
        (state.scanState is ScanState.Scanning || state.scanState is ScanState.Stabilizing)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (state.hasCameraPermission) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val provider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { it.setAnalyzer(executor, analyzer) }

                        runCatching {
                            provider.unbindAll()
                            val camera = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis,
                                imageCapture
                            )
                            cameraRef = camera

                            val scaleDetector = ScaleGestureDetector(
                                ctx,
                                object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                                    override fun onScale(detector: ScaleGestureDetector): Boolean {
                                        val zoomState = camera.cameraInfo.zoomState.value ?: return false
                                        val targetRatio = (zoomState.zoomRatio * detector.scaleFactor)
                                            .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                        camera.cameraControl.setZoomRatio(targetRatio)
                                        return true
                                    }
                                }
                            )
                            previewView.setOnTouchListener { view, event ->
                                scaleDetector.onTouchEvent(event)
                                if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                                    val action = FocusMeteringAction.Builder(point).build()
                                    camera.cameraControl.startFocusAndMetering(action)
                                    view.performClick()
                                }
                                true
                            }
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier.fillMaxSize()
            )

            // ROI Overlay (works naturally for both ISBN barcode and book cover framing)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            ) {
                drawRect(Color.Black.copy(alpha = 0.48f))
                val roiWidth = size.width * 0.74f
                val roiHeight = size.height * 0.30f
                val left = (size.width - roiWidth) / 2f
                val top = (size.height - roiHeight) / 2f - 24.dp.toPx()
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = Size(roiWidth, roiHeight),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    blendMode = BlendMode.Clear
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.9f),
                    topLeft = Offset(left, top),
                    size = Size(roiWidth, roiHeight),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "바코드 스캔 및 표지 촬영을 위해 카메라 권한이 필요합니다.",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        context.startActivity(intent)
                    }) {
                        Text("설정 열기")
                    }
                    OutlinedButton(onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) {
                        Text("갤러리", color = Color.White)
                    }
                }
            }
        }

        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = "닫기", tint = Color.White)
            }
            if (state.hasCameraPermission) {
                IconButton(onClick = viewModel::toggleTorch) {
                    Icon(
                        imageVector = if (state.isTorchOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                        contentDescription = "플래시 토글",
                        tint = Color.White
                    )
                }
            }
        }

        // Bottom unified controls: ISBN auto-scan + cover capture shutter + gallery + manual entry
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val statusMessage = when (val s = state.scanState) {
                is ScanState.Fetching -> "도서 정보 조회 중 (${s.isbn13})"
                is ScanState.RecognizingCover -> "${s.engineLabel}로 표지 분석 중..."
                is ScanState.SearchingCandidates -> "'${s.queryText}' 검색 중..."
                is ScanState.Stabilizing -> "ISBN 인식 중: ${s.isbn13}"
                else -> "바코드 또는 인쇄된 ISBN 숫자를 비추면 자동 인식됩니다. 없으면 표지를 촬영하세요."
            }
            val isBusy = isCapturing ||
                state.scanState is ScanState.Fetching ||
                state.scanState is ScanState.RecognizingCover ||
                state.scanState is ScanState.SearchingCandidates

            Surface(shape = RoundedCornerShape(12.dp), color = Color.Black.copy(alpha = 0.65f)) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    }
                    Text(statusMessage, color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isBusy
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = "갤러리", tint = Color.White)
                    }
                    Text("갤러리", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }

                // Primary circular shutter button for cover recognition
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (canCapture) Color.White else Color.Gray)
                        .clickable(enabled = canCapture) {
                            isCapturing = true
                            analyzer.isPaused.set(true)
                            imageCapture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val rotation = image.imageInfo.rotationDegrees
                                        val bitmap = runCatching { image.toBitmap() }.getOrNull()
                                        image.close()
                                        if (bitmap == null) {
                                            isCapturing = false
                                            viewModel.resetToScanning()
                                            return
                                        }
                                        scope.launch {
                                            val jpegBytes = ImageResizeUtil.compressBitmapToJpeg(bitmap, rotation)
                                            bitmap.recycle()
                                            val isbnFromPhoto = ImageResizeUtil.detectIsbnInJpeg(jpegBytes)
                                            isCapturing = false
                                            viewModel.onCoverImageCaptured(isbnFromPhoto, jpegBytes)
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        isCapturing = false
                                        viewModel.resetToScanning()
                                    }
                                }
                            )
                        }
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onClick = { onManualEntry(null) }) {
                        Text("직접 입력", color = Color.White)
                    }
                }
            }
        }
    }

    when (val s = state.scanState) {
        is ScanState.OcrChipSelection -> {
            var selectedBlocks by remember(s.blocks) {
                mutableStateOf(setOfNotNull(s.blocks.firstOrNull()))
            }
            var manualQuery by remember(s.blocks) {
                mutableStateOf(s.blocks.firstOrNull().orEmpty())
            }
            ModalBottomSheet(onDismissRequest = viewModel::resetToScanning) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "표지 텍스트 선택 (온디바이스 OCR)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (s.blocks.isNotEmpty()) {
                            "AI 인식이 불가해 기기 내 텍스트 인식으로 전환했습니다. (${s.fallbackReason})\n책 제목 칩을 탭해 검색어를 구성하세요."
                        } else {
                            "AI 인식이 불가하고 표지에서 글자를 찾지 못했습니다. (${s.fallbackReason})\n아래에 책 제목을 입력해 바로 검색해 보세요."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (s.blocks.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            s.blocks.forEach { block ->
                                val isSelected = block in selectedBlocks
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedBlocks = if (isSelected) selectedBlocks - block else selectedBlocks + block
                                        manualQuery = s.blocks.filter { it in selectedBlocks }.joinToString(" ")
                                    },
                                    label = { Text(block, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = manualQuery,
                        onValueChange = { manualQuery = it },
                        label = { Text("검색할 도서 제목") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onManualEntry(null) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("직접 입력")
                        }
                        Button(
                            onClick = { viewModel.searchCandidatesManually(manualQuery) },
                            enabled = manualQuery.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("도서 검색")
                        }
                    }
                }
            }
        }

        is ScanState.Candidates -> {
            var editableQuery by remember(s.queryText) { mutableStateOf(s.queryText) }
            ModalBottomSheet(onDismissRequest = viewModel::resetToScanning) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "검색 후보 선택",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = editableQuery,
                            onValueChange = { editableQuery = it },
                            label = { Text("제목 검색어") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.searchCandidatesManually(editableQuery) },
                            enabled = editableQuery.isNotBlank()
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = "재검색")
                        }
                    }

                    if (s.items.isEmpty()) {
                        Text(
                            text = "일치하는 도서를 찾지 못했습니다. 검색어를 수정해 다시 검색하거나 직접 입력해 주세요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { onManualEntry(null) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("직접 입력으로 이동")
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(s.items) { candidate ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.selectCandidate(candidate) }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = candidate.title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = listOfNotNull(
                                                candidate.author.takeIf { it.isNotBlank() },
                                                candidate.publisher,
                                                candidate.pubYear?.toString()
                                            ).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val meta = buildList {
                                            if (candidate.totalPages > 0) add("${candidate.totalPages}p")
                                            if (!candidate.isbn13.isNullOrBlank()) add("ISBN ${candidate.isbn13}")
                                        }.joinToString(" · ")
                                        if (meta.isNotEmpty()) {
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        is ScanState.Duplicate -> {
            val status = s.info.latestSession.status
            val isActive = status == SessionStatus.WISH || status == SessionStatus.READING
            val nextSessionNumber = s.info.latestSession.sessionNumber + 1
            val statusNotice = when (status) {
                SessionStatus.WISH -> "이미 '읽고 싶은 책(WISH)'에 담아둔 도서입니다!"
                SessionStatus.DONE -> "이미 완독한 도서입니다. 중복 구매에 주의하세요!"
                SessionStatus.READING -> "현재 읽고 있는 도서입니다."
                SessionStatus.DROPPED -> "이전에 중단한 도서입니다."
            }
            val tagsText = if (s.info.book.tags.isNotEmpty()) {
                "\n태그: " + s.info.book.tags.joinToString(" ") { "#$it" }
            } else ""
            AlertDialog(
                onDismissRequest = viewModel::resetToScanning,
                title = { Text(if (status == SessionStatus.WISH) "위시리스트에 있는 책입니다" else "이미 서재에 등록된 책입니다") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("$statusNotice\n'${s.info.book.title}' (${s.info.book.author})$tagsText")
                        s.info.primaryLinkUrl?.let { linkUrl ->
                            OutlinedButton(onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)))
                                }
                            }) {
                                Text("서점 / 구매 링크 열기")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { onOpenDetail(s.info.book.id) }) {
                        Text("기존 기록 열기")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!isActive) {
                            TextButton(onClick = { viewModel.startNewSessionForDuplicate(s.info.book.id) }) {
                                Text("${nextSessionNumber}회독 시작")
                            }
                        }
                        TextButton(onClick = viewModel::resetToScanning) {
                            Text("다시 스캔")
                        }
                    }
                }
            )
        }

        is ScanState.FamilyOwned -> {
            val ownerNames = s.owners.joinToString(", ") { it.displayName.ifBlank { it.userId } }
            AlertDialog(
                onDismissRequest = viewModel::resetToScanning,
                title = { Text("가족 책장에 있는 책입니다") },
                text = {
                    Text(
                        "이미 가족이 등록해 둔 도서입니다.\n소유자: $ownerNames\nISBN: ${s.isbn13}"
                    )
                },
                confirmButton = {
                    Button(onClick = viewModel::proceedDespiteFamilyOwned) {
                        Text("그래도 내 책장에 추가")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::resetToScanning) {
                        Text("다시 스캔")
                    }
                }
            )
        }

        is ScanState.Error -> {
            AlertDialog(
                onDismissRequest = viewModel::resetToScanning,
                title = { Text(if (s.isbn13 != null) "도서 조회 실패" else "표지 인식 실패") },
                text = {
                    Text(
                        if (s.isbn13 != null) "${s.message}\n(ISBN: ${s.isbn13})" else s.message
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        if (s.isbn13 != null) viewModel.resolveIsbn(s.isbn13) else viewModel.resetToScanning()
                    }) {
                        Text(if (s.isbn13 != null) "재시도" else "다시 시도")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onManualEntry(s.isbn13) }) {
                            Text("직접 입력")
                        }
                        TextButton(onClick = viewModel::resetToScanning) {
                            Text("닫기")
                        }
                    }
                }
            )
        }

        else -> Unit
    }
}
