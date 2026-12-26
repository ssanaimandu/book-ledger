package com.bookledger.ui.detail

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bookledger.domain.model.BookNote
import com.bookledger.domain.model.EntryMode
import com.bookledger.domain.model.ReadingLog
import com.bookledger.domain.model.SessionStatus
import com.bookledger.ui.components.BookCoverImage
import com.bookledger.ui.components.PageNumberOcr
import com.bookledger.ui.components.QuickLogBottomSheet
import com.bookledger.ui.components.StatusBadge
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
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BookCoverImage(
                        coverUrl = book.coverUrl,
                        coverLocalPath = book.coverLocalPath,
                        contentDescription = book.title,
                        modifier = Modifier
                            .width(96.dp)
                            .height(138.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusBadge(session.status)
                        Text(book.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(book.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = listOfNotNull(book.publisher, book.pubYear?.toString(), book.categoryL1).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        book.isbn13?.let {
                            Text("ISBN $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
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
                        onDelete = { viewModel.deleteNote(note.id) }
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
            onSave = { pageNum, quote, memo, photoBytes ->
                viewModel.addNote(pageNum, quote, memo, photoBytes)
                showAddNoteDialog = false
            }
        )
    }
}

@Composable
private fun NoteRowCard(
    note: BookNote,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val photoFile = remember(note.photoLocalPath) {
        note.photoLocalPath?.takeIf { it.isNotBlank() }?.let { File(context.filesDir, it) }
            ?.takeIf { it.exists() }
    }
    var showFullPhoto by remember { mutableStateOf(false) }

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
                if (photoFile != null) {
                    AsyncImage(
                        model = photoFile,
                        contentDescription = "하이라이트 사진",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showFullPhoto = true }
                    )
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

    if (showFullPhoto && photoFile != null) {
        Dialog(onDismissRequest = { showFullPhoto = false }) {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                Box {
                    AsyncImage(
                        model = photoFile,
                        contentDescription = "하이라이트 사진 확대",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                    )
                    IconButton(
                        onClick = { showFullPhoto = false },
                        modifier = Modifier.align(Alignment.TopEnd)
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "닫기")
                    }
                }
            }
        }
    }
}

@Composable
private fun AddNotePhotoDialog(
    defaultPage: String,
    onDismiss: () -> Unit,
    onSave: (pageNumber: Int?, quoteText: String, memoText: String?, photoBytes: ByteArray?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pageText by remember { mutableStateOf(defaultPage) }
    var quoteText by remember { mutableStateOf("") }
    var memoText by remember { mutableStateOf("") }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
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
                photoBytes = bytes
                photoHint = "사진이 첨부되었습니다. 문자 인식 없이 원본 이미지로 저장됩니다."
            } else {
                photoHint = "사진을 불러오지 못했습니다."
            }
        }
    }

    val pickGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                photoBytes = bytes
                photoHint = "갤러리 사진이 첨부되었습니다."
            } else {
                photoHint = "사진을 불러오지 못했습니다."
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

    val canSave = photoBytes != null || quoteText.isNotBlank() || memoText.isNotBlank()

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
                        Text("촬영")
                    }
                    OutlinedButton(
                        onClick = { pickGalleryLauncher.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("갤러리")
                    }
                }

                photoBytes?.let { bytes ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        AsyncImage(
                            model = bytes,
                            contentDescription = "첨부 사진 미리보기",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        IconButton(
                            onClick = { photoBytes = null; photoHint = null },
                            modifier = Modifier.align(Alignment.TopEnd)
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "사진 제거")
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
                onClick = { onSave(pageText.toIntOrNull(), quoteText, memoText, photoBytes) },
                enabled = canSave
            ) { Text("저장") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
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
