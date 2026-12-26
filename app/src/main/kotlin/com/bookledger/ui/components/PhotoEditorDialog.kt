package com.bookledger.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

private enum class PhotoEditMode {
    CROP,
    HIGHLIGHT
}

private enum class CropDragTarget {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    MOVE
}

private val HIGHLIGHT_COLORS = listOf(
    Color(0xFFFFEB3B), // 노랑
    Color(0xFF69F0AE), // 연두
    Color(0xFFFF80AB), // 핑크
    Color(0xFF40C4FF)  // 하늘
)

private val HIGHLIGHT_WIDTHS = listOf(
    "얇게" to 0.018f,
    "보통" to 0.032f,
    "굵게" to 0.050f
)

@Composable
fun PhotoEditorDialog(
    imageBytes: ByteArray,
    title: String = "사진 편집",
    enableHighlighter: Boolean = true,
    initialBookAspect: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (ByteArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    var rotationDegrees by remember { mutableIntStateOf(0) }
    var mode by remember { mutableStateOf(PhotoEditMode.CROP) }
    var cropRect by remember { mutableStateOf(NormalizedCropRect()) }
    var strokes by remember { mutableStateOf<List<HighlightStroke>>(emptyList()) }
    var activeStroke by remember { mutableStateOf<HighlightStroke?>(null) }
    var selectedColor by remember { mutableStateOf(HIGHLIGHT_COLORS.first()) }
    var selectedWidthFraction by remember { mutableStateOf(HIGHLIGHT_WIDTHS[1].second) }
    var isSaving by remember { mutableStateOf(false) }

    var previewBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var initializedPreset by remember { mutableStateOf(false) }

    LaunchedEffect(imageBytes, rotationDegrees) {
        val bmp = withContext(Dispatchers.Default) {
            PhotoBitmapEditor.decodeAndRotate(imageBytes, rotationDegrees)
        }
        previewBitmap = bmp
        if (bmp != null && initialBookAspect && !initializedPreset) {
            cropRect = NormalizedCropRect.bookCoverPreset(bmp.width, bmp.height)
            initializedPreset = true
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0D0F14))
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF151922))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss, enabled = !isSaving) {
                        Icon(Icons.Outlined.Close, contentDescription = "취소", tint = Color.White)
                    }
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            rotationDegrees = (rotationDegrees + 90) % 360
                            cropRect = NormalizedCropRect()
                            strokes = emptyList()
                            activeStroke = null
                        },
                        enabled = !isSaving
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.RotateRight,
                            contentDescription = "90도 회전",
                            tint = Color.White
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = {
                            isSaving = true
                            scope.launch {
                                val edited = withContext(Dispatchers.Default) {
                                    PhotoBitmapEditor.applyEdits(
                                        rawBytes = imageBytes,
                                        rotationDegrees = rotationDegrees,
                                        cropRect = cropRect,
                                        strokes = strokes
                                    )
                                }
                                isSaving = false
                                if (edited != null) onConfirm(edited) else onDismiss()
                            }
                        },
                        enabled = !isSaving && previewBitmap != null
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text("적용")
                        }
                    }
                }
            }

            // Mode selector
            if (enableHighlighter) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF151922))
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mode == PhotoEditMode.CROP,
                        onClick = { mode = PhotoEditMode.CROP },
                        leadingIcon = { Icon(Icons.Outlined.Crop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("자르기") }
                    )
                    FilterChip(
                        selected = mode == PhotoEditMode.HIGHLIGHT,
                        onClick = { mode = PhotoEditMode.HIGHLIGHT },
                        leadingIcon = { Icon(Icons.Outlined.Draw, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("형광펜") }
                    )
                }
            }

            // Main editing canvas
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = previewBitmap
                if (bmp == null) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    val density = LocalDensity.current
                    val maxWpx = with(density) { maxWidth.toPx() }
                    val maxHpx = with(density) { maxHeight.toPx() }
                    val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
                    val boxAspect = maxWpx / maxHpx
                    val dispW: Float
                    val dispH: Float
                    if (imgAspect > boxAspect) {
                        dispW = maxWpx
                        dispH = maxWpx / imgAspect
                    } else {
                        dispH = maxHpx
                        dispW = maxHpx * imgAspect
                    }
                    val dispWdp = with(density) { dispW.toDp() }
                    val dispHdp = with(density) { dispH.toDp() }

                    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                    var dragTarget by remember { mutableStateOf(CropDragTarget.NONE) }

                    Box(modifier = Modifier.size(dispWdp, dispHdp)) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = "편집할 사진",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Highlighter + Crop overlay canvas
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(mode, selectedColor, selectedWidthFraction, dispW, dispH) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            val nx = (start.x / dispW).coerceIn(0f, 1f)
                                            val ny = (start.y / dispH).coerceIn(0f, 1f)
                                            if (mode == PhotoEditMode.HIGHLIGHT) {
                                                activeStroke = HighlightStroke(
                                                    colorArgb = selectedColor.toArgb(),
                                                    widthFraction = selectedWidthFraction,
                                                    points = listOf(nx to ny)
                                                )
                                            } else {
                                                val threshold = 48f / minOf(dispW, dispH)
                                                val c = cropRect
                                                dragTarget = when {
                                                    hypot(nx - c.left, ny - c.top) < threshold * 1.4f -> CropDragTarget.TOP_LEFT
                                                    hypot(nx - c.right, ny - c.top) < threshold * 1.4f -> CropDragTarget.TOP_RIGHT
                                                    hypot(nx - c.left, ny - c.bottom) < threshold * 1.4f -> CropDragTarget.BOTTOM_LEFT
                                                    hypot(nx - c.right, ny - c.bottom) < threshold * 1.4f -> CropDragTarget.BOTTOM_RIGHT
                                                    nx in c.left..c.right && ny in c.top..c.bottom -> CropDragTarget.MOVE
                                                    else -> CropDragTarget.NONE
                                                }
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val dx = dragAmount.x / dispW
                                            val dy = dragAmount.y / dispH
                                            if (mode == PhotoEditMode.HIGHLIGHT) {
                                                val nx = (change.position.x / dispW).coerceIn(0f, 1f)
                                                val ny = (change.position.y / dispH).coerceIn(0f, 1f)
                                                activeStroke = activeStroke?.let { s ->
                                                    s.copy(points = s.points + (nx to ny))
                                                }
                                            } else {
                                                val c = cropRect
                                                cropRect = when (dragTarget) {
                                                    CropDragTarget.TOP_LEFT -> c.copy(left = c.left + dx, top = c.top + dy).normalized()
                                                    CropDragTarget.TOP_RIGHT -> c.copy(right = c.right + dx, top = c.top + dy).normalized()
                                                    CropDragTarget.BOTTOM_LEFT -> c.copy(left = c.left + dx, bottom = c.bottom + dy).normalized()
                                                    CropDragTarget.BOTTOM_RIGHT -> c.copy(right = c.right + dx, bottom = c.bottom + dy).normalized()
                                                    CropDragTarget.MOVE -> {
                                                        val w = c.right - c.left
                                                        val h = c.bottom - c.top
                                                        val nl = (c.left + dx).coerceIn(0f, 1f - w)
                                                        val nt = (c.top + dy).coerceIn(0f, 1f - h)
                                                        NormalizedCropRect(nl, nt, nl + w, nt + h)
                                                    }
                                                    CropDragTarget.NONE -> c
                                                }
                                            }
                                        },
                                        onDragEnd = {
                                            if (mode == PhotoEditMode.HIGHLIGHT) {
                                                activeStroke?.let { strokes = strokes + it }
                                                activeStroke = null
                                            }
                                            dragTarget = CropDragTarget.NONE
                                        },
                                        onDragCancel = {
                                            activeStroke = null
                                            dragTarget = CropDragTarget.NONE
                                        }
                                    )
                                }
                        ) {
                            val maxDim = maxOf(size.width, size.height)
                            val allStrokes = if (activeStroke != null) strokes + activeStroke!! else strokes
                            allStrokes.forEach { stroke ->
                                if (stroke.points.isEmpty()) return@forEach
                                val drawColor = Color(stroke.colorArgb).copy(alpha = 0.58f)
                                val sw = (stroke.widthFraction * maxDim).coerceAtLeast(4f)
                                if (stroke.points.size == 1) {
                                    val (px, py) = stroke.points.first()
                                    drawCircle(
                                        color = drawColor,
                                        radius = sw / 2f,
                                        center = Offset(px * size.width, py * size.height),
                                        blendMode = BlendMode.Multiply
                                    )
                                } else {
                                    val path = Path()
                                    val (sx, sy) = stroke.points.first()
                                    path.moveTo(sx * size.width, sy * size.height)
                                    for (i in 1 until stroke.points.size) {
                                        val (px, py) = stroke.points[i]
                                        path.lineTo(px * size.width, py * size.height)
                                    }
                                    drawPath(
                                        path = path,
                                        color = drawColor,
                                        style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                        blendMode = BlendMode.Multiply
                                    )
                                }
                            }

                            // Dimmed crop region + frame + corner handles
                            val l = cropRect.left * size.width
                            val t = cropRect.top * size.height
                            val r = cropRect.right * size.width
                            val b = cropRect.bottom * size.height
                            val dim = Color.Black.copy(alpha = if (mode == PhotoEditMode.CROP) 0.55f else 0.35f)
                            drawRect(dim, Offset(0f, 0f), Size(size.width, t))
                            drawRect(dim, Offset(0f, b), Size(size.width, size.height - b))
                            drawRect(dim, Offset(0f, t), Size(l, b - t))
                            drawRect(dim, Offset(r, t), Size(size.width - r, b - t))

                            drawRect(
                                color = Color.White,
                                topLeft = Offset(l, t),
                                size = Size(r - l, b - t),
                                style = Stroke(width = 2.dp.toPx())
                            )

                            if (mode == PhotoEditMode.CROP) {
                                val gridColor = Color.White.copy(alpha = 0.32f)
                                val cw = (r - l) / 3f
                                val ch = (b - t) / 3f
                                for (i in 1..2) {
                                    drawLine(gridColor, Offset(l + cw * i, t), Offset(l + cw * i, b), 1.dp.toPx())
                                    drawLine(gridColor, Offset(l, t + ch * i), Offset(r, t + ch * i), 1.dp.toPx())
                                }
                                val handleRadius = 9.dp.toPx()
                                listOf(
                                    Offset(l, t),
                                    Offset(r, t),
                                    Offset(l, b),
                                    Offset(r, b)
                                ).forEach { corner ->
                                    drawCircle(Color.White, radius = handleRadius, center = corner)
                                    drawCircle(Color(0xFF4F46E5), radius = handleRadius * 0.55f, center = corner)
                                }
                            }
                        }
                    }
                }
            }

            // Bottom tool bar
            Surface(
                color = Color(0xFF151922),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (mode == PhotoEditMode.CROP) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { cropRect = NormalizedCropRect() },
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("전체 영역", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = {
                                val bmp = previewBitmap ?: return@OutlinedButton
                                cropRect = NormalizedCropRect.bookCoverPreset(bmp.width, bmp.height)
                            },
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("2:3 책 표지", color = Color.White)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                HIGHLIGHT_COLORS.forEach { color ->
                                    val selected = color == selectedColor
                                    Box(
                                        modifier = Modifier
                                            .size(if (selected) 32.dp else 28.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                            .border(
                                                width = if (selected) 3.dp else 1.dp,
                                                color = if (selected) Color.White else Color.Gray,
                                                shape = CircleShape
                                            )
                                            .clickable { selectedColor = color }
                                    )
                                }
                            }
                            Row {
                                IconButton(
                                    onClick = { if (strokes.isNotEmpty()) strokes = strokes.dropLast(1) },
                                    enabled = strokes.isNotEmpty()
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Outlined.Undo,
                                        contentDescription = "실행 취소",
                                        tint = if (strokes.isNotEmpty()) Color.White else Color.Gray
                                    )
                                }
                                IconButton(
                                    onClick = { strokes = emptyList() },
                                    enabled = strokes.isNotEmpty()
                                ) {
                                    Icon(
                                        Icons.Outlined.DeleteSweep,
                                        contentDescription = "형광펜 모두 지우기",
                                        tint = if (strokes.isNotEmpty()) Color.White else Color.Gray
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HIGHLIGHT_WIDTHS.forEach { (label, frac) ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selectedWidthFraction == frac) selectedColor else Color(0xFF262B38),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selectedWidthFraction = frac }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selectedWidthFraction == frac) Color.Black else Color.White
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
}
