package com.bookledger.ui.detail

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bookledger.domain.model.BookNote
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.ReadingLog
import com.bookledger.domain.model.SessionStatus
import com.bookledger.ui.components.BlurredCoverBackdrop
import com.bookledger.ui.components.ExpressiveSurfaceCard
import com.bookledger.ui.components.HalfStarRatingBar
import com.bookledger.ui.components.PageNumberOcr
import com.bookledger.ui.components.PhotoEditorDialog
import com.bookledger.ui.components.QuickLogBottomSheet
import com.bookledger.ui.components.StatusBadge
import com.bookledger.ui.components.TactileBookCover
import com.bookledger.ui.components.TempCaptureFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailScreen(
    viewModel: BookDetailViewModel,
    onBack: () -> Unit,
    onEditBook: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showDeleteBookDialog by remember { mutableStateOf(false) }
    var showCompleteDialog by remember { mutableStateOf(false) }
    var showAddNoteDialog by remember { mutableStateOf(false) }
    var totalPagesPrompt by remember { mutableStateOf<Int?>(null) }
    var donePrompt by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is BookDetailUiEffect.OpenExternalUrl -> {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(effect.url)))
                    }.onFailure {
                        snackbarHostState.showSnackbar("링크를 열 수 있는 앱이 없습니다.")
                    }
                }
                is BookDetailUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is BookDetailUiEffect.ShowUndoDeleteSnackbar -> {
                    val result = snackbarHostState.showSnackbar(
                        message = "기록을 삭제했습니다.",
                        actionLabel = "실행 취소",
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoDeleteLog(effect.deletedLog)
                    }
                }
                is BookDetailUiEffect.PromptUpdateTotalPages -> totalPagesPrompt = effect.suggestedTotalPages
                is BookDetailUiEffect.PromptMarkDone -> donePrompt = true
                BookDetailUiEffect.BookDeleted -> onBack()
            }
        }
    }

    val book = state.book
    val session = state.selectedSession

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("도서 상세") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로")
                    }
                },
                actions = {
                    if (book != null) {
                        IconButton(onClick = { onEditBook(book.id) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "도서 수정")
                        }
                        IconButton(onClick = { showDeleteBookDialog = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "도서 삭제")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (session != null && session.status != SessionStatus.DONE) {
                FloatingActionButton(onClick = viewModel::openAddLogSheet) {
                    Icon(Icons.Outlined.Add, contentDescription = "페이지 기록")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (book == null || session == null) {
            return@Scaffold
        }

        val hasOtherActive = state.sessions.any {
            it.id != session.id && (it.status == SessionStatus.WISH || it.status == SessionStatus.READING)
        }
        val progress = if (book.totalPages > 0) {
            (session.currentPage.toFloat() / book.totalPages.toFloat()).coerceIn(0f, 1f)
        } else 0f

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        BlurredCoverBackdrop(
                            coverUrl = book.coverUrl,
                            coverLocalPath = book.coverLocalPath,
                            scrimColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.matchParentSize()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TactileBookCover(
                                coverUrl = book.coverUrl,
                                coverLocalPath = book.coverLocalPath,
                                contentDescription = book.title,
                                cornerRadius = 10.dp,
                                shadowElevation = 10.dp,
                                modifier = Modifier
                                    .width(102.dp)
                                    .height(148.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StatusBadge(session.status)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = book.ownershipType.displayName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(book.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(book.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = listOfNotNull(
                                        book.publisher,
                                        book.pubYear?.toString(),
                                        book.categoryL1,
                                        book.shelfName?.let { "책장: $it" }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                book.lentTo?.takeIf { it.isNotBlank() }?.let { lent ->
                                    Text(
                                        text = "대여자: $lent",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                                book.isbn13?.let {
                                    Text("ISBN $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            item {
                var draftRating by remember(book.id, book.rating) { mutableStateOf(book.rating) }
                ExpressiveSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "내 평가",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (draftRating > 0f) {
                            TextButton(
                                onClick = {
                                    draftRating = 0f
                                    viewModel.updateRating(0f)
                                }
                            ) {
                                Text("초기화")
                            }
                        }
                    }
                    HalfStarRatingBar(
                        rating = draftRating,
                        onRatingChange = { draftRating = it },
                        onRatingChangeFinished = { finalRating ->
                            draftRating = finalRating
                            viewModel.updateRating(finalRating)
                        }
                    )
                    Text(
                        text = "별을 좌우로 드래그하거나 탭해 0.0~5.0(반 개 단위)으로 평가하세요. (가족 책장에는 공유되지 않습니다)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            book.dueDate?.let { dueStr ->
                item {
                    val due = runCatching { LocalDate.parse(dueStr) }.getOrNull()
                    if (due != null) {
                        val isDone = session.status == SessionStatus.DONE
                        val days = ChronoUnit.DAYS.between(state.logicalToday, due)
                        val bannerText = when {
                            isDone -> "도서관 반납일: $dueStr (완독)"
                            days < 0 -> "도서관 반납일: $dueStr · 연체 +${-days}일"
                            days == 0L -> "도서관 반납일: $dueStr · 오늘 반납"
                            else -> "도서관 반납일: $dueStr · D-$days"
                        }
                        Surface(
                            color = when {
                                isDone -> MaterialTheme.colorScheme.surfaceVariant
                                days <= 1 -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Event,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = when {
                                        isDone -> MaterialTheme.colorScheme.onSurfaceVariant
                                        days <= 1 -> MaterialTheme.colorScheme.onErrorContainer
                                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                                    }
                                )
                                Text(
                                    text = bannerText,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = when {
                                        isDone -> MaterialTheme.colorScheme.onSurfaceVariant
                                        days <= 1 -> MaterialTheme.colorScheme.onErrorContainer
                                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (state.links.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.links.forEach { link ->
                            AssistChip(
                                onClick = { viewModel.openLink(link.url) },
                                label = { Text(link.label) },
                                trailingIcon = {
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            )
                        }
                    }
                }
            }

            if (state.sessions.size > 1) {
                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.sessions.forEach { s ->
                            FilterChip(
                                selected = s.id == session.id,
                                onClick = { viewModel.selectSession(s.id) },
                                label = { Text("${s.sessionNumber}회독") }
                            )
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (book.totalPages > 0) {
                                    "${session.currentPage} / ${book.totalPages}p (${(progress * 100).toInt()}%)"
                                } else {
                                    "${session.currentPage}p / 미지정"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "누적 ${state.totalDeltaPages}p",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (book.totalPages > 0) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        }
                        val dates = listOfNotNull(
                            session.startedDate?.let { "시작 $it" },
                            session.finishedDate?.let { "완독 $it" }
                        ).joinToString(" · ")
                        if (dates.isNotEmpty()) {
                            Text(dates, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (session.status) {
                                SessionStatus.WISH -> {
                                    Button(onClick = viewModel::openAddLogSheet) { Text("읽기 시작") }
                                    OutlinedButton(onClick = { viewModel.changeStatus(SessionStatus.DONE, false) }) { Text("완독 처리") }
                                }
                                SessionStatus.READING -> {
                                    Button(onClick = { showCompleteDialog = true }) { Text("완독") }
                                    OutlinedButton(onClick = { viewModel.changeStatus(SessionStatus.DROPPED) }) { Text("중단") }
                                    if (state.logs.isEmpty()) {
                                        TextButton(onClick = { viewModel.changeStatus(SessionStatus.WISH) }) { Text("읽고 싶음으로") }
                                    }
                                }
                                SessionStatus.DROPPED -> {
                                    if (!hasOtherActive) {
                                        Button(onClick = { viewModel.changeStatus(SessionStatus.READING) }) { Text("이어 읽기") }
                                    }
                                }
                                SessionStatus.DONE -> {
                                    if (!hasOtherActive) {
                                        Button(onClick = viewModel::startNewSession) {
                                            Text("${state.sessions.maxOf { it.sessionNumber } + 1}회독 시작")
                                        }
                                        OutlinedButton(onClick = { viewModel.changeStatus(SessionStatus.READING) }) {
                                            Text("읽는 중으로 되돌리기")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text("독서 기록", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            if (state.logs.isEmpty()) {
                item {
                    Text(
                        text = "아직 기록이 없습니다. 우측 하단 + 버튼으로 첫 기록을 추가해 보세요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(state.logs, key = { it.id }) { log ->
                    LogRowCard(
                        log = log,
                        onEdit = { viewModel.openEditLogSheet(log) },
                        onDelete = { viewModel.deleteLog(log) }
                    )
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "독서 메모 & 하이라이트 (${state.notes.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = { showAddNoteDialog = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("문장/메모 추가")
                    }
                }
            }

            if (state.notes.isEmpty()) {
                item {
                    Text(
                        text = "인상 깊은 구절을 사진으로 촬영하거나 메모로 남겨 보세요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(state.notes, key = { "note_${it.id}" }) { note ->
                    NoteRowCard(
                        note = note,
                        onDelete = { viewModel.deleteNote(note.id) },
                        onMessage = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
                    )
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (state.showQuickLogSheet && book != null && session != null) {
        val editing = state.editingLog
        val defaultDate = editing?.let { runCatching { LocalDate.parse(it.readDate) }.getOrNull() } ?: state.logicalToday
        val initialValue = when {
            editing == null -> ""
            editing.entryMode == EntryMode.CHECKPOINT -> editing.endPage?.toString().orEmpty()
            else -> editing.deltaPages.toString()
        }
        QuickLogBottomSheet(
            bookTitle = book.title,
            currentPage = if (editing != null && editing.entryMode == EntryMode.CHECKPOINT) {
                editing.startPage ?: 0
            } else session.currentPage,
            totalPages = book.totalPages,
            defaultDate = defaultDate,
            initialMode = editing?.entryMode ?: EntryMode.CHECKPOINT,
            initialValue = initialValue,
            errorMessage = state.logError,
            confirmLabel = if (editing == null) "저장" else "수정",
            onDismiss = viewModel::dismissLogSheet,
            onSubmit = viewModel::submitLog
        )
    }

    if (showCompleteDialog && book != null && session != null) {
        val hasRemaining = book.totalPages > session.currentPage
        AlertDialog(
            onDismissRequest = { showCompleteDialog = false },
            title = { Text("완독 처리") },
            text = {
                Text(
                    if (hasRemaining) {
                        "남은 ${book.totalPages - session.currentPage}p를 오늘 독서 기록으로 자동 추가할까요?"
                    } else {
                        "현재 세션을 완독 상태로 전환합니다."
                    }
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.changeStatus(SessionStatus.DONE, recordRemainingPages = hasRemaining)
                    showCompleteDialog = false
                }) { Text(if (hasRemaining) "기록 추가 후 완독" else "완독") }
            },
            dismissButton = {
                Row {
                    if (hasRemaining) {
                        TextButton(onClick = {
                            viewModel.changeStatus(SessionStatus.DONE, recordRemainingPages = false)
                            showCompleteDialog = false
                        }) { Text("기록 없이 완독") }
                    }
                    TextButton(onClick = { showCompleteDialog = false }) { Text("취소") }
                }
            }
        )
    }

    if (donePrompt) {
        AlertDialog(
            onDismissRequest = { donePrompt = false },
            title = { Text("완독 처리") },
            text = { Text("마지막 페이지에 도달했습니다. 완독 상태로 전환할까요?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.changeStatus(SessionStatus.DONE, recordRemainingPages = false)
                    donePrompt = false
                }) { Text("완독 처리") }
            },
            dismissButton = {
                TextButton(onClick = { donePrompt = false }) { Text("계속 읽기") }
            }
        )
    }

    totalPagesPrompt?.let { suggested ->
        AlertDialog(
            onDismissRequest = { totalPagesPrompt = null },
            title = { Text("총 페이지 수 업데이트") },
            text = { Text("입력한 페이지가 총 페이지 수를 초과했습니다. 총 페이지 수를 ${suggested}p로 업데이트할까요?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateTotalPages(suggested)
                    totalPagesPrompt = null
                }) { Text("업데이트") }
            },
            dismissButton = {
                TextButton(onClick = { totalPagesPrompt = null }) { Text("유지") }
            }
        )
    }

    if (showDeleteBookDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteBookDialog = false },
            title = { Text("도서 삭제") },
            text = { Text("이 도서와 연결된 모든 회독 및 독서 기록이 영구적으로 삭제됩니다.") },
            confirmButton = {
                Button(onClick = {
                    showDeleteBookDialog = false
                    viewModel.deleteBook()
                }) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteBookDialog = false }) { Text("취소") }
            }
        )
    }

    if (showAddNoteDialog) {
        AddNotePhotoDialog(
            defaultPage = session?.currentPage?.takeIf { it > 0 }?.toString().orEmpty(),
            onDismiss = { showAddNoteDialog = false },
            onSave = { pageNum, quote, memo, photoBytesList ->
                viewModel.addNote(pageNum, quote, memo, photoBytesList)
                showAddNoteDialog = false
            }
        )
    }
}

@Composable
private fun NoteRowCard(
    note: BookNote,
    onDelete: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val photoFiles = remember(note.photoLocalPath) {
        note.photoPaths.mapNotNull { rel ->
            File(context.filesDir, rel).takeIf { it.exists() }
        }
    }
    var viewerInitialIndex by remember { mutableStateOf<Int?>(null) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                if (note.pageNumber != null) {
                    Text(
                        "p.${note.pageNumber}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (photoFiles.size == 1) {
                    AsyncImage(
                        model = photoFiles.first(),
                        contentDescription = "하이라이트 사진",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { viewerInitialIndex = 0 }
                    )
                } else if (photoFiles.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        photoFiles.forEachIndexed { idx, file ->
                            Box(
                                modifier = Modifier
                                    .width(148.dp)
                                    .height(148.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewerInitialIndex = idx }
                            ) {
                                AsyncImage(
                                    model = file,
                                    contentDescription = "하이라이트 사진 ${idx + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Surface(
                                    color = Color.Black.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = "${idx + 1}/${photoFiles.size}",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                if (note.quoteText.isNotBlank()) {
                    Text(
                        "\"${note.quoteText}\"",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (!note.memoText.isNullOrBlank()) {
                    Text(
                        note.memoText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "메모 삭제")
            }
        }
    }

    viewerInitialIndex?.let { startIdx ->
        HighlightPhotoViewerDialog(
            photoFiles = photoFiles,
            initialIndex = startIdx,
            onDismiss = { viewerInitialIndex = null },
            onSavedMessage = onMessage
        )
    }
}

@Composable
private fun HighlightPhotoViewerDialog(
    photoFiles: List<File>,
    initialIndex: Int,
    onDismiss: () -> Unit,
    onSavedMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var currentIndex by remember(photoFiles) { mutableStateOf(initialIndex.coerceIn(0, (photoFiles.size - 1).coerceAtLeast(0))) }
    var scale by remember(currentIndex) { mutableStateOf(1f) }
    var offsetX by remember(currentIndex) { mutableStateOf(0f) }
    var offsetY by remember(currentIndex) { mutableStateOf(0f) }
    var statusText by remember { mutableStateOf<String?>(null) }

    val activeFile = photoFiles.getOrNull(currentIndex) ?: return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(currentIndex) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            if (newScale > 1f) {
                                val maxX = (newScale - 1f) * size.width * 0.5f
                                val maxY = (newScale - 1f) * size.height * 0.5f
                                offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                                offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = activeFile,
                    contentDescription = "하이라이트 사진 확대",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        }
                )
            }

            // Top controls: index, zoom buttons, download, close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (photoFiles.size > 1) "${currentIndex + 1} / ${photoFiles.size}" else "사진 보기",
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 8.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val next = (scale - 0.75f).coerceAtLeast(1f)
                        scale = next
                        if (next == 1f) { offsetX = 0f; offsetY = 0f }
                    }) {
                        Icon(Icons.Outlined.ZoomOut, contentDescription = "축소", tint = Color.White)
                    }
                    TextButton(onClick = { scale = 1f; offsetX = 0f; offsetY = 0f }) {
                        Text("${(scale * 100).toInt()}%", color = Color.White)
                    }
                    IconButton(onClick = { scale = (scale + 0.75f).coerceAtMost(5f) }) {
                        Icon(Icons.Outlined.ZoomIn, contentDescription = "확대", tint = Color.White)
                    }
                    IconButton(onClick = {
                        scope.launch {
                            val ok = saveImageFileToGallery(context, activeFile)
                            val msg = if (ok) "갤러리(Pictures/BookLedger)에 저장했습니다." else "사진 저장에 실패했습니다."
                            statusText = msg
                            onSavedMessage(msg)
                        }
                    }) {
                        Icon(Icons.Outlined.Download, contentDescription = "갤러리에 저장", tint = Color.White)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "닫기", tint = Color.White)
                    }
                }
            }

            if (photoFiles.size > 1) {
                IconButton(
                    onClick = { currentIndex = (currentIndex - 1).coerceAtLeast(0) },
                    enabled = currentIndex > 0,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                ) {
                    Icon(
                        Icons.Outlined.ChevronLeft,
                        contentDescription = "이전 사진",
                        tint = if (currentIndex > 0) Color.White else Color.Gray
                    )
                }
                IconButton(
                    onClick = { currentIndex = (currentIndex + 1).coerceAtMost(photoFiles.lastIndex) },
                    enabled = currentIndex < photoFiles.lastIndex,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                ) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = "다음 사진",
                        tint = if (currentIndex < photoFiles.lastIndex) Color.White else Color.Gray
                    )
                }
            }

            statusText?.let { msg ->
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

private suspend fun saveImageFileToGallery(context: Context, sourceFile: File): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath) ?: return@withContext false
            val fileName = "BookLedger_${System.currentTimeMillis()}.jpg"
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/BookLedger")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                    throw IllegalStateException("compress failed")
                }
            } ?: return@withContext false
            bitmap.recycle()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        }.getOrDefault(false)
    }

@Composable
private fun AddNotePhotoDialog(
    defaultPage: String,
    onDismiss: () -> Unit,
    onSave: (pageNumber: Int?, quoteText: String, memoText: String?, photoBytesList: List<ByteArray>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pageText by remember { mutableStateOf(defaultPage) }
    var quoteText by remember { mutableStateOf("") }
    var memoText by remember { mutableStateOf("") }
    var photoBytesList by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var editingPhotoIndex by remember { mutableStateOf<Int?>(null) }
    var photoHint by remember { mutableStateOf<String?>(null) }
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
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { capture.file.readBytes() }.getOrNull().also { capture.file.delete() }
            }
            if (bytes != null) {
                val updated = photoBytesList + bytes
                photoBytesList = updated
                editingPhotoIndex = updated.lastIndex
                photoHint = "사진 ${updated.size}장이 첨부되었습니다. 추가 촬영/편집이 가능합니다."
            } else {
                photoHint = "사진을 불러오지 못했습니다."
            }
        }
    }

    val pickGalleryMultipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
            }
            if (added.isNotEmpty()) {
                photoBytesList = photoBytesList + added
                photoHint = "사진 ${added.size}장을 추가했습니다 (총 ${photoBytesList.size}장)."
            } else {
                photoHint = "선택한 사진을 불러오지 못했습니다."
            }
        }
    }

    val launchCamera = {
        val capture = PageNumberOcr.createTempCaptureFile(context)
        pendingCapture = capture
        takePictureLauncher.launch(capture.uri)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera() else photoHint = "카메라 권한이 거부되었습니다."
    }

    val canSave = photoBytesList.isNotEmpty() || quoteText.isNotBlank() || memoText.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("하이라이트 사진 / 메모 추가") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = pageText,
                    onValueChange = { pageText = it.filter(Char::isDigit) },
                    label = { Text("페이지 번호 (선택)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) launchCamera() else permLauncher.launch(Manifest.permission.CAMERA)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("촬영 추가")
                    }
                    OutlinedButton(
                        onClick = { pickGalleryMultipleLauncher.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("갤러리 다중선택")
                    }
                }

                if (photoBytesList.isNotEmpty()) {
                    Text(
                        "첨부 사진 ${photoBytesList.size}장",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        photoBytesList.forEachIndexed { idx, bytes ->
                            Box(
                                modifier = Modifier
                                    .width(108.dp)
                                    .height(108.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            ) {
                                AsyncImage(
                                    model = bytes,
                                    contentDescription = "첨부 사진 ${idx + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                IconButton(
                                    onClick = { editingPhotoIndex = idx },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(2.dp)
                                        .size(26.dp)
                                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                                ) {
                                    Icon(
                                        Icons.Outlined.Edit,
                                        contentDescription = "사진 편집",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        photoBytesList = photoBytesList.filterIndexed { i, _ -> i != idx }
                                        photoHint = if (photoBytesList.isEmpty()) null else "총 ${photoBytesList.size}장 첨부됨"
                                    },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(2.dp)
                                        .size(26.dp)
                                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "사진 제거",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                photoHint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                OutlinedTextField(
                    value = quoteText,
                    onValueChange = { quoteText = it },
                    label = { Text("문장 / 캡션 (선택)") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = memoText,
                    onValueChange = { memoText = it },
                    label = { Text("내 생각 (선택)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(pageText.toIntOrNull(), quoteText, memoText, photoBytesList) },
                enabled = canSave
            ) { Text("저장") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )

    editingPhotoIndex?.let { targetIdx ->
        val targetBytes = photoBytesList.getOrNull(targetIdx)
        if (targetBytes != null) {
            PhotoEditorDialog(
                imageBytes = targetBytes,
                title = "하이라이트 편집 (${targetIdx + 1}/${photoBytesList.size})",
                enableHighlighter = true,
                initialBookAspect = false,
                onDismiss = { editingPhotoIndex = null },
                onConfirm = { edited ->
                    photoBytesList = photoBytesList.mapIndexed { i, b -> if (i == targetIdx) edited else b }
                    editingPhotoIndex = null
                }
            )
        }
    }
}

@Composable
private fun LogRowCard(
    log: ReadingLog,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(log.readDate, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val desc = if (log.entryMode == EntryMode.CHECKPOINT) {
                    "${log.startPage ?: 0}p → ${log.endPage ?: 0}p (+${log.deltaPages}p)"
                } else {
                    "발췌독 +${log.deltaPages}p"
                }
                Text(desc, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "기록 삭제")
            }
        }
    }
}
