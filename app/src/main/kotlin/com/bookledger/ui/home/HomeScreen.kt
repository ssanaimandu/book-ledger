package com.bookledger.ui.home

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.LibraryBookItem
import com.bookledger.domain.model.LibrarySortOption
import com.bookledger.domain.model.SessionStatus
import com.bookledger.ui.components.BookCoverImage
import com.bookledger.ui.components.QuickLogBottomSheet
import com.bookledger.ui.components.StatusBadge
import com.bookledger.ui.components.displayLabel
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    snackbarHostState: SnackbarHostState,
    onBookClick: (Long) -> Unit,
    onScanClick: () -> Unit,
    onManualAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSortMenu by remember { mutableStateOf(false) }
    var donePrompt by remember { mutableStateOf<HomeUiEffect.PromptMarkDone?>(null) }
    var totalPagesPrompt by remember { mutableStateOf<HomeUiEffect.PromptUpdateTotalPages?>(null) }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is HomeUiEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is HomeUiEffect.PromptMarkDone -> donePrompt = effect
                is HomeUiEffect.PromptUpdateTotalPages -> totalPagesPrompt = effect
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                placeholder = { Text("제목 또는 저자 검색") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                            Icon(Icons.Outlined.Clear, contentDescription = "검색어 지우기")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { showSortMenu = true }) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "정렬")
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    val options = listOf(
                        LibrarySortOption.RECENT_LOG to "최근 기록순",
                        LibrarySortOption.RECENT_REGISTERED to "최근 등록순",
                        LibrarySortOption.TITLE to "제목순",
                        LibrarySortOption.PROGRESS to "진행률순"
                    )
                    options.forEach { (option, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    fontWeight = if (state.sortOption == option) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                viewModel.onSortOptionChange(option)
                                showSortMenu = false
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.selectedStatus == null,
                onClick = { viewModel.onStatusFilterChange(null) },
                label = { Text("전체") }
            )
            listOf(
                SessionStatus.READING,
                SessionStatus.WISH,
                SessionStatus.DONE,
                SessionStatus.DROPPED
            ).forEach { status ->
                FilterChip(
                    selected = state.selectedStatus == status,
                    onClick = { viewModel.onStatusFilterChange(status) },
                    label = { Text(status.displayLabel()) }
                )
            }
        }

        if (state.availableTags.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.availableTags.forEach { tag ->
                    FilterChip(
                        selected = state.selectedTag == tag,
                        onClick = { viewModel.onTagFilterChange(tag) },
                        label = { Text("#$tag") }
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (!state.isLoading && state.books.isEmpty()) {
            EmptyLibraryState(
                hasFilter = state.selectedStatus != null || state.selectedTag != null || state.searchQuery.isNotBlank(),
                onScanClick = onScanClick,
                onManualAddClick = onManualAddClick,
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(state.books, key = { it.book.id }) { item ->
                    LibraryBookCard(
                        item = item,
                        logicalToday = state.logicalToday,
                        onClick = { onBookClick(item.book.id) },
                        onQuickLogClick = { viewModel.openQuickLog(item) }
                    )
                }
            }
        }
    }

    state.quickLogTarget?.let { target ->
        QuickLogBottomSheet(
            bookTitle = target.book.title,
            currentPage = target.latestSession.currentPage,
            totalPages = target.book.totalPages,
            defaultDate = state.logicalToday,
            errorMessage = state.quickLogError,
            onDismiss = viewModel::dismissQuickLog,
            onSubmit = viewModel::submitQuickLog
        )
    }

    donePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { donePrompt = null },
            title = { Text("완독 처리") },
            text = { Text("'${prompt.title}'의 마지막 페이지에 도달했습니다. 완독 상태로 전환할까요?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.markSessionDone(prompt.sessionId, prompt.date)
                    donePrompt = null
                }) { Text("완독 처리") }
            },
            dismissButton = {
                TextButton(onClick = { donePrompt = null }) { Text("계속 읽기") }
            }
        )
    }

    totalPagesPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { totalPagesPrompt = null },
            title = { Text("총 페이지 수 업데이트") },
            text = { Text("입력한 페이지가 총 페이지 수를 초과했습니다. 총 페이지 수를 ${prompt.suggestedTotalPages}p로 업데이트할까요?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateBookTotalPages(prompt.bookId, prompt.suggestedTotalPages)
                    totalPagesPrompt = null
                }) { Text("업데이트") }
            },
            dismissButton = {
                TextButton(onClick = { totalPagesPrompt = null }) { Text("유지") }
            }
        )
    }
}

@Composable
private fun LibraryBookCard(
    item: LibraryBookItem,
    logicalToday: LocalDate,
    onClick: () -> Unit,
    onQuickLogClick: () -> Unit
) {
    val totalPages = item.book.totalPages
    val currentPage = item.latestSession.currentPage
    val progress = if (totalPages > 0) (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f) else 0f
    val showDeltaHint = currentPage == 0 && item.totalDeltaPages > 0

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BookCoverImage(
                coverUrl = item.book.coverUrl,
                coverLocalPath = item.book.coverLocalPath,
                contentDescription = item.book.title,
                modifier = Modifier
                    .width(68.dp)
                    .height(98.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(item.latestSession.status)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = item.book.categoryL1,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.sessionCount > 1) {
                        Text(
                            text = "${item.latestSession.sessionNumber}회독",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                item.book.dueDate?.let { dueStr ->
                    val due = runCatching { LocalDate.parse(dueStr) }.getOrNull()
                    if (due != null) {
                        val isDone = item.latestSession.status == SessionStatus.DONE
                        val days = ChronoUnit.DAYS.between(logicalToday, due)
                        val label = when {
                            isDone -> "반납일 $dueStr (완독)"
                            days < 0 -> "반납일 $dueStr · 연체 +${-days}일"
                            days == 0L -> "반납일 $dueStr · 오늘 반납"
                            else -> "반납일 $dueStr · D-$days"
                        }
                        Surface(
                            color = when {
                                isDone -> MaterialTheme.colorScheme.surfaceVariant
                                days <= 1 -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    isDone -> MaterialTheme.colorScheme.onSurfaceVariant
                                    days <= 1 -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (item.book.tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item.book.tags.take(4).forEach { tag ->
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Text(
                    text = item.book.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                if (totalPages > 0) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val pageLabel = buildString {
                        if (totalPages > 0) {
                            append("$currentPage / ${totalPages}p (${(progress * 100).toInt()}%)")
                        } else {
                            append("${currentPage}p / 미지정")
                        }
                        if (showDeltaHint) {
                            append(" · 누적 ${item.totalDeltaPages}p")
                        }
                    }
                    Text(
                        text = pageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.latestSession.status == SessionStatus.READING || item.latestSession.status == SessionStatus.WISH) {
                        TextButton(
                            onClick = onQuickLogClick,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("기록", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(
    hasFilter: Boolean,
    onScanClick: () -> Unit,
    onManualAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.MenuBook,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (hasFilter) "조건에 맞는 도서가 없습니다." else "서재가 비어 있습니다.",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilter) "검색어나 상태 필터를 변경해 보세요." else "ISBN 바코드를 스캔하거나 직접 도서를 등록해 보세요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!hasFilter) {
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onScanClick) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("바코드 스캔")
                }
                OutlinedButton(onClick = onManualAddClick) {
                    Text("직접 입력")
                }
            }
        }
    }
}
