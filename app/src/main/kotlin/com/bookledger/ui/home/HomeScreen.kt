package com.bookledger.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookledger.domain.model.Book
import com.bookledger.domain.model.LibraryBookItem
import com.bookledger.domain.model.LibrarySortOption
import com.bookledger.domain.model.LibraryViewMode
import com.bookledger.domain.model.OwnershipType
import com.bookledger.domain.model.ReadingSession
import com.bookledger.domain.model.SessionStatus
import com.bookledger.ui.components.BlurredCoverBackdrop
import com.bookledger.ui.components.BookshelfPlank
import com.bookledger.ui.components.CompactStarRatingBadge
import com.bookledger.ui.components.EmptyBookshelfIllustration
import com.bookledger.ui.components.ExpressiveLoadingView
import com.bookledger.ui.components.ExpressiveMorphingChip
import com.bookledger.ui.components.QuickLogBottomSheet
import com.bookledger.ui.components.StatusBadge
import com.bookledger.ui.components.TactileBookCover
import com.bookledger.ui.components.displayLabel
import com.bookledger.ui.theme.AppThemeStyle
import com.bookledger.ui.theme.BookLedgerTheme
import com.bookledger.ui.theme.withTabularNumbers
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

    HomeScreenContent(
        state = state,
        onBookClick = onBookClick,
        onScanClick = onScanClick,
        onManualAddClick = onManualAddClick,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onSortOptionChange = viewModel::onSortOptionChange,
        onToggleViewMode = viewModel::toggleViewMode,
        onStatusFilterChange = viewModel::onStatusFilterChange,
        onOwnershipFilterChange = viewModel::onOwnershipFilterChange,
        onShelfFilterChange = viewModel::onShelfFilterChange,
        onTagFilterChange = viewModel::onTagFilterChange,
        onQuickLogClick = viewModel::openQuickLog,
        onEnterSelectionMode = viewModel::enterSelectionMode,
        onToggleBookSelection = viewModel::toggleBookSelection,
        onSelectAllVisible = viewModel::selectAllVisible,
        onExitSelectionMode = viewModel::exitSelectionMode,
        onBulkAddTag = viewModel::bulkAddTag,
        onBulkSetShelf = viewModel::bulkSetShelfName,
        onBulkChangeStatus = viewModel::bulkChangeStatus,
        onBulkSetOwnership = viewModel::bulkSetOwnershipType,
        onBulkDelete = viewModel::bulkDeleteSelected,
        modifier = modifier
    )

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreenContent(
    state: HomeUiState,
    onBookClick: (Long) -> Unit,
    onScanClick: () -> Unit,
    onManualAddClick: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSortOptionChange: (LibrarySortOption) -> Unit,
    onToggleViewMode: () -> Unit,
    onStatusFilterChange: (SessionStatus?) -> Unit,
    onOwnershipFilterChange: (OwnershipType?) -> Unit,
    onShelfFilterChange: (String?) -> Unit,
    onTagFilterChange: (String?) -> Unit,
    onQuickLogClick: (LibraryBookItem) -> Unit,
    onEnterSelectionMode: (Long?) -> Unit,
    onToggleBookSelection: (Long) -> Unit,
    onSelectAllVisible: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onBulkAddTag: (String) -> Unit,
    onBulkSetShelf: (String?) -> Unit,
    onBulkChangeStatus: (SessionStatus) -> Unit,
    onBulkSetOwnership: (OwnershipType) -> Unit,
    onBulkDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSortMenu by remember { mutableStateOf(false) }
    var showDetailFilterSheet by remember { mutableStateOf(false) }
    var showBulkTagDialog by remember { mutableStateOf(false) }
    var showBulkShelfDialog by remember { mutableStateOf(false) }
    var showBulkStatusDialog by remember { mutableStateOf(false) }
    var showBulkOwnershipDialog by remember { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    val activeDetailFilterCount = listOfNotNull(
        state.selectedOwnership,
        state.selectedShelf,
        state.selectedTag
    ).size

    val hasAnyFilter = state.selectedStatus != null ||
        activeDetailFilterCount > 0 ||
        state.searchQuery.isNotBlank()

    // Hero book: most recent READING book when browsing unfiltered library
    val heroBook = remember(state.books, hasAnyFilter, state.isSelectionMode) {
        if (!hasAnyFilter && !state.isSelectionMode) {
            state.books.firstOrNull { it.latestSession.status == SessionStatus.READING }
        } else {
            null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (state.isSelectionMode) {
                SelectionHeaderBar(
                    selectedCount = state.selectedBookIds.size,
                    totalVisibleCount = state.books.size,
                    onSelectAll = onSelectAllVisible,
                    onClose = onExitSelectionMode
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = state.searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text("제목, 저자, 책장 검색", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { onSearchQueryChange("") }) {
                                    Icon(Icons.Outlined.Clear, contentDescription = "검색어 지우기")
                                }
                            }
                        },
                        singleLine = true,
                        shape = CircleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleViewMode()
                        }
                    ) {
                        Icon(
                            imageVector = if (state.viewMode == LibraryViewMode.LIST) {
                                Icons.Outlined.GridView
                            } else {
                                Icons.AutoMirrored.Outlined.ViewList
                            },
                            contentDescription = if (state.viewMode == LibraryViewMode.LIST) "책장 그리드 보기" else "목록 보기"
                        )
                    }
                    FilledTonalIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onEnterSelectionMode(null)
                        }
                    ) {
                        Icon(Icons.Outlined.Checklist, contentDescription = "서재 일괄 정리")
                    }
                    Box {
                        FilledTonalIconButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "정렬")
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            LibrarySortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.displayName,
                                            fontWeight = if (state.sortOption == option) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        onSortOptionChange(option)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Row 1: Sort indicator + Status chips + Detail Filter trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExpressiveMorphingChip(
                    selected = state.sortOption != LibrarySortOption.RECENT_LOG,
                    label = state.sortOption.displayName,
                    leadingIcon = Icons.AutoMirrored.Outlined.Sort,
                    onClick = { showSortMenu = true },
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                ExpressiveMorphingChip(
                    selected = state.selectedStatus == null,
                    label = "전체",
                    onClick = { onStatusFilterChange(null) }
                )
                listOf(
                    SessionStatus.READING,
                    SessionStatus.WISH,
                    SessionStatus.DONE,
                    SessionStatus.DROPPED
                ).forEach { status ->
                    ExpressiveMorphingChip(
                        selected = state.selectedStatus == status,
                        label = status.displayLabel(),
                        onClick = { onStatusFilterChange(status) }
                    )
                }
                ExpressiveMorphingChip(
                    selected = activeDetailFilterCount > 0,
                    label = if (activeDetailFilterCount > 0) "상세 $activeDetailFilterCount" else "상세",
                    leadingIcon = Icons.Outlined.Tune,
                    onClick = { showDetailFilterSheet = true },
                    selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    selectedContentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }

            Spacer(Modifier.height(6.dp))

            // Row 2: Direct ownership + recommended/library tag quick filters on first page
            val quickTags = remember(state.availableTags, state.recommendedTags) {
                (state.availableTags + state.recommendedTags).distinct().take(10)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OwnershipType.entries.forEach { ownership ->
                    ExpressiveMorphingChip(
                        selected = state.selectedOwnership == ownership,
                        label = ownership.shortLabel(),
                        leadingIcon = ownership.icon(),
                        onClick = { onOwnershipFilterChange(ownership) },
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        unselectedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                }
                quickTags.forEach { tag ->
                    val isOwnedTag = tag in state.availableTags
                    ExpressiveMorphingChip(
                        selected = state.selectedTag == tag,
                        label = if (isOwnedTag) "#$tag" else "추천 #$tag",
                        onClick = { onTagFilterChange(tag) },
                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        selectedContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        unselectedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                }
            }

            if (state.selectedShelf != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExpressiveMorphingChip(
                        selected = true,
                        label = "${state.selectedShelf} ×",
                        leadingIcon = Icons.Outlined.CollectionsBookmark,
                        onClick = { onShelfFilterChange(state.selectedShelf) },
                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        selectedContentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            when {
                state.isLoading -> {
                    ExpressiveLoadingView(
                        message = "서재를 불러오는 중...",
                        modifier = Modifier.weight(1f)
                    )
                }

                state.books.isEmpty() -> {
                    EmptyBookshelfView(
                        hasFilter = hasAnyFilter,
                        onScanClick = onScanClick,
                        onManualAddClick = onManualAddClick,
                        modifier = Modifier.weight(1f)
                    )
                }

                state.viewMode == LibraryViewMode.GRID -> {
                    val shelfRows = remember(state.books) { state.books.chunked(3) }
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (heroBook != null) {
                            item(key = "hero_${heroBook.book.id}") {
                                CurrentlyReadingHeroCard(
                                    item = heroBook,
                                    onClick = { onBookClick(heroBook.book.id) },
                                    onQuickLogClick = { onQuickLogClick(heroBook) }
                                )
                            }
                        }
                        items(shelfRows.size, key = { idx -> "shelf_row_$idx" }) { rowIndex ->
                            val rowBooks = shelfRows[rowIndex]
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Bottom
                                ) {
                                    rowBooks.forEach { item ->
                                        BookshelfGridBookItem(
                                            item = item,
                                            logicalToday = state.logicalToday,
                                            isSelectionMode = state.isSelectionMode,
                                            isSelected = item.book.id in state.selectedBookIds,
                                            onClick = {
                                                if (state.isSelectionMode) {
                                                    onToggleBookSelection(item.book.id)
                                                } else {
                                                    onBookClick(item.book.id)
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (state.isSelectionMode) {
                                                    onToggleBookSelection(item.book.id)
                                                } else {
                                                    onEnterSelectionMode(item.book.id)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - rowBooks.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                BookshelfPlank()
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (heroBook != null) {
                            item(key = "hero_${heroBook.book.id}") {
                                CurrentlyReadingHeroCard(
                                    item = heroBook,
                                    onClick = { onBookClick(heroBook.book.id) },
                                    onQuickLogClick = { onQuickLogClick(heroBook) }
                                )
                            }
                        }
                        items(state.books, key = { it.book.id }) { item ->
                            LibraryBookCard(
                                item = item,
                                logicalToday = state.logicalToday,
                                isSelectionMode = state.isSelectionMode,
                                isSelected = item.book.id in state.selectedBookIds,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        onToggleBookSelection(item.book.id)
                                    } else {
                                        onBookClick(item.book.id)
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (state.isSelectionMode) {
                                        onToggleBookSelection(item.book.id)
                                    } else {
                                        onEnterSelectionMode(item.book.id)
                                    }
                                },
                                onQuickLogClick = { onQuickLogClick(item) }
                            )
                        }
                    }
                }
            }
        }

        // Expressive floating toolbar for bulk library organization
        if (state.isSelectionMode && state.selectedBookIds.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { showBulkTagDialog = true }) {
                        Icon(Icons.Outlined.LocalOffer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("태그")
                    }
                    TextButton(onClick = { showBulkShelfDialog = true }) {
                        Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("책장")
                    }
                    TextButton(onClick = { showBulkOwnershipDialog = true }) {
                        Icon(Icons.Outlined.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("소장")
                    }
                    TextButton(onClick = { showBulkStatusDialog = true }) {
                        Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("상태")
                    }
                    TextButton(
                        onClick = { showBulkDeleteConfirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("삭제")
                    }
                }
            }
        }
    }

    if (showDetailFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDetailFilterSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("상세 필터", style = MaterialTheme.typography.titleLarge)
                    if (activeDetailFilterCount > 0) {
                        TextButton(onClick = {
                            state.selectedOwnership?.let(onOwnershipFilterChange)
                            state.selectedShelf?.let(onShelfFilterChange)
                            state.selectedTag?.let(onTagFilterChange)
                        }) {
                            Text("초기화")
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("소장 형태", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OwnershipType.entries.forEach { ownership ->
                            ExpressiveMorphingChip(
                                selected = state.selectedOwnership == ownership,
                                label = ownership.displayName,
                                leadingIcon = ownership.icon(),
                                onClick = { onOwnershipFilterChange(ownership) },
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                if (state.availableShelves.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("커스텀 책장", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            state.availableShelves.forEach { shelf ->
                                ExpressiveMorphingChip(
                                    selected = state.selectedShelf == shelf,
                                    label = shelf,
                                    leadingIcon = Icons.Outlined.CollectionsBookmark,
                                    onClick = { onShelfFilterChange(shelf) },
                                    selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    selectedContentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("정렬 기준", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LibrarySortOption.entries.forEach { option ->
                            ExpressiveMorphingChip(
                                selected = state.sortOption == option,
                                label = option.displayName,
                                onClick = { onSortOptionChange(option) }
                            )
                        }
                    }
                }

                val sheetTags = (state.availableTags + state.recommendedTags).distinct()
                if (sheetTags.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("태그 (내 태그 · 추천 태그)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            sheetTags.forEach { tag ->
                                val isOwned = tag in state.availableTags
                                ExpressiveMorphingChip(
                                    selected = state.selectedTag == tag,
                                    label = if (isOwned) "#$tag" else "추천 #$tag",
                                    onClick = { onTagFilterChange(tag) }
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = { showDetailFilterSheet = false },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("적용 완료 (${state.books.size}권)")
                }
            }
        }
    }

    if (showBulkTagDialog) {
        BulkTextInputDialog(
            title = "일괄 태그 추가 (${state.selectedBookIds.size}권)",
            label = "추가할 태그",
            placeholder = "예: 추천도서, 2026",
            confirmLabel = "추가",
            allowEmpty = false,
            onDismiss = { showBulkTagDialog = false },
            onConfirm = { value ->
                showBulkTagDialog = false
                onBulkAddTag(value)
            }
        )
    }

    if (showBulkShelfDialog) {
        BulkTextInputDialog(
            title = "일괄 책장 이동 (${state.selectedBookIds.size}권)",
            label = "책장 이름 (비우면 해제)",
            placeholder = "예: 인생책, 올해 필독서",
            confirmLabel = "적용",
            allowEmpty = true,
            suggestions = state.availableShelves,
            onDismiss = { showBulkShelfDialog = false },
            onConfirm = { value ->
                showBulkShelfDialog = false
                onBulkSetShelf(value.trim().takeIf { it.isNotEmpty() })
            }
        )
    }

    if (showBulkStatusDialog) {
        AlertDialog(
            onDismissRequest = { showBulkStatusDialog = false },
            title = { Text("일괄 상태 변경 (${state.selectedBookIds.size}권)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        SessionStatus.WISH,
                        SessionStatus.READING,
                        SessionStatus.DONE,
                        SessionStatus.DROPPED
                    ).forEach { status ->
                        FilledTonalButton(
                            onClick = {
                                showBulkStatusDialog = false
                                onBulkChangeStatus(status)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(status.displayLabel())
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBulkStatusDialog = false }) { Text("취소") }
            }
        )
    }

    if (showBulkOwnershipDialog) {
        AlertDialog(
            onDismissRequest = { showBulkOwnershipDialog = false },
            title = { Text("일괄 소장 형태 변경 (${state.selectedBookIds.size}권)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OwnershipType.entries.forEach { ownership ->
                        FilledTonalButton(
                            onClick = {
                                showBulkOwnershipDialog = false
                                onBulkSetOwnership(ownership)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(ownership.displayName)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBulkOwnershipDialog = false }) { Text("취소") }
            }
        )
    }

    if (showBulkDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("선택한 도서 삭제") },
            text = { Text("선택한 ${state.selectedBookIds.size}권과 관련 독서 기록·메모가 모두 삭제됩니다. 계속할까요?") },
            confirmButton = {
                Button(
                    onClick = {
                        showBulkDeleteConfirm = false
                        onBulkDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("삭제")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("취소") }
            }
        )
    }
}

/**
 * Atmospheric Hero banner featuring the book currently being read.
 */
@Composable
private fun CurrentlyReadingHeroCard(
    item: LibraryBookItem,
    onClick: () -> Unit,
    onQuickLogClick: () -> Unit
) {
    val totalPages = item.book.totalPages
    val currentPage = item.latestSession.currentPage
    val progress = if (totalPages > 0) (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f) else 0f
    val percent = (progress * 100).toInt()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            BlurredCoverBackdrop(
                coverUrl = item.book.coverUrl,
                coverLocalPath = item.book.coverLocalPath,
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
                    coverUrl = item.book.coverUrl,
                    coverLocalPath = item.book.coverLocalPath,
                    contentDescription = item.book.title,
                    cornerRadius = 10.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .width(86.dp)
                        .height(126.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoStories,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "지금 읽고 있는 책",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = item.book.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.book.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (totalPages > 0) {
                        Spacer(Modifier.height(2.dp))
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (totalPages > 0) "$percent% · ${currentPage}/${totalPages}p" else "${currentPage}p",
                            style = MaterialTheme.typography.labelMedium.withTabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onQuickLogClick,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("기록", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyBookshelfView(
    hasFilter: Boolean,
    onScanClick: () -> Unit,
    onManualAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        EmptyBookshelfIllustration()
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (hasFilter) "조건에 맞는 도서가 없습니다." else "나만의 첫 책장을 채워보세요",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilter) {
                "검색어나 필터 조건을 변경해 보세요."
            } else {
                "바코드를 스캔하거나 책 표지를 찍어 간편하게 등록할 수 있어요."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (!hasFilter) {
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onScanClick) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("바코드 스캔")
                }
                FilledTonalButton(onClick = onManualAddClick) {
                    Text("직접 입력")
                }
            }
        }
    }
}

@Composable
private fun SelectionHeaderBar(
    selectedCount: Int,
    totalVisibleCount: Int,
    onSelectAll: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "선택 취소",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Text(
                    text = "${selectedCount}권 선택됨",
                    style = MaterialTheme.typography.titleMedium.withTabularNumbers(),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            TextButton(onClick = onSelectAll) {
                Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (selectedCount == totalVisibleCount && totalVisibleCount > 0) "전체 해제" else "전체 선택")
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfGridBookItem(
    item: LibraryBookItem,
    logicalToday: LocalDate,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalPages = item.book.totalPages
    val currentPage = item.latestSession.currentPage
    val progress = if (totalPages > 0) (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f) else 0f
    val isExpiredLibrary = item.book.isLibraryLoanExpired(logicalToday)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                else Color.Transparent
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            TactileBookCover(
                coverUrl = item.book.coverUrl,
                coverLocalPath = item.book.coverLocalPath,
                contentDescription = item.book.title,
                cornerRadius = 8.dp,
                shadowElevation = if (isExpiredLibrary) 2.dp else 7.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
            )
            if (isExpiredLibrary) {
                // Subtle translucent veil indicating this library book is no longer in possession
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 8.dp, bottomEnd = 8.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.36f))
                )
            }
            // Top-left ownership / returned-not-held icon badge
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp),
                shape = CircleShape,
                color = if (isExpiredLibrary) {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
                }
            ) {
                Icon(
                    imageVector = if (isExpiredLibrary) Icons.Outlined.EventBusy else item.book.ownershipType.icon(),
                    contentDescription = if (isExpiredLibrary) "반납 완료(미보유)" else item.book.ownershipType.displayName,
                    tint = if (isExpiredLibrary) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .padding(4.dp)
                        .size(14.dp)
                )
            }
            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else if (item.book.rating > 0f) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
                ) {
                    CompactStarRatingBadge(
                        rating = item.book.rating,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
            if (totalPages > 0 && currentPage > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(2.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape)
                    )
                }
            }
        }
        Text(
            text = item.book.title,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryBookCard(
    item: LibraryBookItem,
    logicalToday: LocalDate,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onQuickLogClick: () -> Unit
) {
    val totalPages = item.book.totalPages
    val currentPage = item.latestSession.currentPage
    val progress = if (totalPages > 0) (currentPage.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f) else 0f
    val showDeltaHint = currentPage == 0 && item.totalDeltaPages > 0

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(24.dp)
                )
            }
            TactileBookCover(
                coverUrl = item.book.coverUrl,
                coverLocalPath = item.book.coverLocalPath,
                contentDescription = item.book.title,
                cornerRadius = 8.dp,
                shadowElevation = 5.dp,
                modifier = Modifier
                    .width(70.dp)
                    .height(104.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(item.latestSession.status)
                    val isExpiredLibrary = item.book.isLibraryLoanExpired(logicalToday)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = if (isExpiredLibrary) Icons.Outlined.EventBusy else item.book.ownershipType.icon(),
                            contentDescription = null,
                            tint = if (isExpiredLibrary) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        val ownershipLabel = when {
                            isExpiredLibrary -> "도서관·미보유"
                            item.book.ownershipType == OwnershipType.LENT_OUT && !item.book.lentTo.isNullOrBlank() ->
                                "대여:${item.book.lentTo}"
                            else -> item.book.ownershipType.shortLabel()
                        }
                        Text(
                            text = ownershipLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isExpiredLibrary) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    item.book.shelfName?.takeIf { it.isNotBlank() }?.let { shelf ->
                        Text(
                            text = "· $shelf",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.sessionCount > 1) {
                        Text(
                            text = "${item.latestSession.sessionNumber}회독",
                            style = MaterialTheme.typography.labelSmall.withTabularNumbers(),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    CompactStarRatingBadge(rating = item.book.rating)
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
                                isDone -> MaterialTheme.colorScheme.surfaceContainerHigh
                                days <= 1 -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.withTabularNumbers(),
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    isDone -> MaterialTheme.colorScheme.onSurfaceVariant
                                    days <= 1 -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (totalPages > 0) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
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
                        style = MaterialTheme.typography.labelSmall.withTabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isSelectionMode && (item.latestSession.status == SessionStatus.READING || item.latestSession.status == SessionStatus.WISH)) {
                        FilledTonalButton(
                            onClick = onQuickLogClick,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("기록", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private fun OwnershipType.icon(): ImageVector = when (this) {
    OwnershipType.OWNED_PAPER -> Icons.AutoMirrored.Outlined.MenuBook
    OwnershipType.EBOOK -> Icons.Outlined.TabletAndroid
    OwnershipType.LIBRARY -> Icons.Outlined.AccountBalance
    OwnershipType.LENT_OUT -> Icons.Outlined.CardGiftcard
    OwnershipType.WISHLIST -> Icons.Outlined.FavoriteBorder
}

private fun OwnershipType.shortLabel(): String = when (this) {
    OwnershipType.OWNED_PAPER -> "종이책"
    OwnershipType.EBOOK -> "전자책"
    OwnershipType.LIBRARY -> "도서관"
    OwnershipType.LENT_OUT -> "대여 중"
    OwnershipType.WISHLIST -> "위시"
}

@Composable
private fun BulkTextInputDialog(
    title: String,
    label: String,
    placeholder: String,
    confirmLabel: String,
    allowEmpty: Boolean,
    suggestions: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(30) },
                    label = { Text(label) },
                    placeholder = { Text(placeholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (suggestions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        suggestions.forEach { suggestion ->
                            ExpressiveMorphingChip(
                                selected = value == suggestion,
                                label = suggestion,
                                onClick = { value = suggestion }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = allowEmpty || value.isNotBlank()
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
}

@Preview(name = "Home Light (Hero + List)", showBackground = true)
@Composable
private fun HomeScreenLightPreview() {
    BookLedgerTheme(themeStyle = AppThemeStyle.DYNAMIC_EXPRESSIVE, darkTheme = false) {
        HomeScreenContent(
            state = previewHomeState(),
            onBookClick = {},
            onScanClick = {},
            onManualAddClick = {},
            onSearchQueryChange = {},
            onSortOptionChange = {},
            onToggleViewMode = {},
            onStatusFilterChange = {},
            onOwnershipFilterChange = {},
            onShelfFilterChange = {},
            onTagFilterChange = {},
            onQuickLogClick = {},
            onEnterSelectionMode = {},
            onToggleBookSelection = {},
            onSelectAllVisible = {},
            onExitSelectionMode = {},
            onBulkAddTag = {},
            onBulkSetShelf = {},
            onBulkChangeStatus = {},
            onBulkSetOwnership = {},
            onBulkDelete = {}
        )
    }
}

@Preview(name = "Home Dark (Bookshelf Grid)", showBackground = true)
@Composable
private fun HomeScreenDarkPreview() {
    BookLedgerTheme(themeStyle = AppThemeStyle.DYNAMIC_EXPRESSIVE, darkTheme = true) {
        HomeScreenContent(
            state = previewHomeState().copy(viewMode = LibraryViewMode.GRID),
            onBookClick = {},
            onScanClick = {},
            onManualAddClick = {},
            onSearchQueryChange = {},
            onSortOptionChange = {},
            onToggleViewMode = {},
            onStatusFilterChange = {},
            onOwnershipFilterChange = {},
            onShelfFilterChange = {},
            onTagFilterChange = {},
            onQuickLogClick = {},
            onEnterSelectionMode = {},
            onToggleBookSelection = {},
            onSelectAllVisible = {},
            onExitSelectionMode = {},
            onBulkAddTag = {},
            onBulkSetShelf = {},
            onBulkChangeStatus = {},
            onBulkSetOwnership = {},
            onBulkDelete = {}
        )
    }
}

private fun previewHomeState(): HomeUiState = HomeUiState(
    isLoading = false,
    availableShelves = listOf("인생책", "2026 필독서"),
    availableTags = listOf("개발", "소설"),
    books = listOf(
        LibraryBookItem(
            book = Book(
                id = 1L,
                uuid = "u1",
                isbn13 = "9788966260959",
                title = "클린 코드",
                author = "로버트 C. 마틴",
                totalPages = 584,
                tags = listOf("개발"),
                ownershipType = OwnershipType.OWNED_PAPER,
                shelfName = "인생책"
            ),
            latestSession = ReadingSession(
                id = 1L,
                uuid = "s1",
                bookId = 1L,
                activeBookId = 1L,
                sessionNumber = 1,
                status = SessionStatus.READING,
                currentPage = 240
            ),
            lastReadDate = "2026-12-27",
            totalDeltaPages = 240,
            sessionCount = 1
        )
    )
)
