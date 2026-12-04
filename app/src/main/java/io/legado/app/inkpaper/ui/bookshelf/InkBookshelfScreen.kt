package io.legado.app.inkpaper.ui.bookshelf

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.inkpaper.design.BookshelfLayoutMode
import io.legado.app.inkpaper.design.InkBookCover
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkPageHeader
import io.legado.app.inkpaper.design.InkSwitch
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.design.InkThemeController
import io.legado.app.inkpaper.design.InkThemeFamily
import io.legado.app.inkpaper.ui.search.InkAddBookUrlSheet
import io.legado.app.inkpaper.ui.search.InkBookUrlResolveResult
import io.legado.app.inkpaper.ui.search.InkBookUrlResolver
import io.legado.app.inkpaper.ui.settings.InkLocalImportSheet
import io.legado.app.utils.startActivityForBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class ShelfFilterEntry(
    val label: String,
    val filter: ShelfFilter,
) {
    fun isSelected(selected: ShelfFilter): Boolean = when (filter) {
        is ShelfFilter.Group -> (selected as? ShelfFilter.Group)?.group?.groupId == filter.group.groupId
        else -> filter == selected
    }
}

private fun shelfFilterEntries(groups: List<BookGroup>): List<ShelfFilterEntry> = buildList {
    add(ShelfFilterEntry("全部", ShelfFilter.All))
    add(ShelfFilterEntry("在读", ShelfFilter.Reading))
    add(ShelfFilterEntry("已读完", ShelfFilter.Finished))
    add(ShelfFilterEntry("本地", ShelfFilter.Local))
    groups.forEach { group ->
        add(ShelfFilterEntry(group.groupName, ShelfFilter.Group(group)))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun InkBookshelfScreen(
    onOpenSearch: () -> Unit,
    onOpenDetail: (Book) -> Unit,
    onOpenBookSources: () -> Unit,
    onOpenBackup: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: InkBookshelfViewModel = viewModel(),
) {
    val colors = InkTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uiPrefs by InkThemeController.prefs.collectAsStateWithLifecycle()
    val books by viewModel.filteredBooks.collectAsStateWithLifecycle()
    val allBooks by viewModel.allBooks.collectAsStateWithLifecycle()
    val userGroups by viewModel.userGroups.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val continueBook by viewModel.continueBook.collectAsStateWithLifecycle()
    val enabledSourceCount by viewModel.enabledSourceCount.collectAsStateWithLifecycle()

    var showMoreSheet by remember { mutableStateOf(false) }
    var showLocalImportSheet by remember { mutableStateOf(false) }
    var showAddUrlSheet by remember { mutableStateOf(false) }
    var isAddingUrl by remember { mutableStateOf(false) }
    var urlAddError by remember { mutableStateOf<String?>(null) }
    var urlNeedSource by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var actionBook by remember { mutableStateOf<Book?>(null) }
    var confirmRemoveBook by remember { mutableStateOf<Book?>(null) }

    val filterEntries = remember(userGroups) { shelfFilterEntries(userGroups) }

    val stageBook = continueBook
    val showStageCard = uiPrefs.showContinueCard && stageBook != null &&
        selectedFilter is ShelfFilter.All
    val gridBooks = if (showStageCard && stageBook != null) {
        books.filterNot { it.bookUrl == stageBook.bookUrl }
    } else {
        books
    }

    val onOpenBook: (Book) -> Unit = { context.startActivityForBook(it) }
    val onLongPressBook: (Book) -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        actionBook = it
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        InkPageHeader(
            title = "书架",
            actions = {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        InkThemeController.setBookshelfLayoutMode(
                            if (uiPrefs.bookshelfLayoutMode == BookshelfLayoutMode.STUDY_STAGE) {
                                BookshelfLayoutMode.FEED_LIST
                            } else {
                                BookshelfLayoutMode.STUDY_STAGE
                            },
                        )
                    },
                ) {
                    Icon(
                        imageVector = if (uiPrefs.bookshelfLayoutMode == BookshelfLayoutMode.STUDY_STAGE) {
                            Icons.Outlined.ViewAgenda
                        } else {
                            Icons.Outlined.GridView
                        },
                        contentDescription = if (uiPrefs.bookshelfLayoutMode == BookshelfLayoutMode.STUDY_STAGE) {
                            "切换为信息流视图"
                        } else {
                            "切换为书房视图"
                        },
                        tint = colors.ink,
                    )
                }
                IconButton(onClick = onOpenSearch) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "搜索",
                        tint = colors.ink,
                    )
                }
                IconButton(onClick = { showMoreSheet = true }) {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = "更多",
                        tint = colors.ink,
                    )
                }
            },
        )

        AnimatedContent(
            targetState = uiPrefs.bookshelfLayoutMode,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "bookshelfLayout",
            modifier = Modifier.fillMaxSize(),
        ) { mode ->
            when {
                allBooks.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (enabledSourceCount == 0) {
                            ColdStartOnboardingCard(
                                onImportLocal = { showLocalImportSheet = true },
                                onOpenBookSources = onOpenBookSources,
                                onOpenBackup = onOpenBackup,
                            )
                        } else {
                            InkEmptyState(
                                title = "书架还是空的",
                                subtitle = "去搜索想读的小说，或导入本地 TXT / EPUB 书籍",
                                actionLabel = "搜索找书",
                                onAction = onOpenSearch,
                            )
                        }
                    }
                }

                mode == BookshelfLayoutMode.FEED_LIST -> {
                    FeedShelfContent(
                        books = books,
                        continueBook = continueBook,
                        selectedFilter = selectedFilter,
                        filterEntries = filterEntries,
                        onSelectFilter = viewModel::selectFilter,
                        onOpenBook = onOpenBook,
                        onLongPressBook = onLongPressBook,
                    )
                }

                else -> {
                    StudyStageShelf(
                        books = books,
                        gridBooks = gridBooks,
                        showStageCard = showStageCard,
                        continueBook = continueBook,
                        selectedFilter = selectedFilter,
                        filterEntries = filterEntries,
                        onSelectFilter = viewModel::selectFilter,
                        onOpenBook = onOpenBook,
                        onLongPressBook = onLongPressBook,
                    )
                }
            }
        }
    }

    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
            contentColor = colors.ink,
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                InkListRow(
                    title = "显示「案头在读」卡片",
                    trailing = {
                        InkSwitch(
                            checked = uiPrefs.showContinueCard,
                            onCheckedChange = { InkThemeController.setShowContinueCard(it) },
                        )
                    },
                )
                InkListRow(
                    title = "导入本地书籍",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.FileOpen,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = {
                        showMoreSheet = false
                        showLocalImportSheet = true
                    },
                )
                InkListRow(
                    title = "链接 / 番茄 ID 加书",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.Link,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = {
                        showMoreSheet = false
                        urlAddError = null
                        urlNeedSource = false
                        showAddUrlSheet = true
                    },
                )
                InkListRow(
                    title = "书源管理",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    showDivider = false,
                    onClick = {
                        showMoreSheet = false
                        onOpenBookSources()
                    },
                )
            }
        }
    }

    if (showLocalImportSheet) {
        InkLocalImportSheet(onDismiss = { showLocalImportSheet = false })
    }

    if (showAddUrlSheet) {
        InkAddBookUrlSheet(
            isLoading = isAddingUrl,
            errorMessage = urlAddError,
            showOpenSourcesHint = urlNeedSource,
            onDismiss = { showAddUrlSheet = false },
            onSubmit = { input ->
                scope.launch {
                    isAddingUrl = true
                    urlAddError = null
                    urlNeedSource = false
                    val result = withContext(Dispatchers.IO) {
                        InkBookUrlResolver.resolve(input)
                    }
                    isAddingUrl = false
                    when (result) {
                        is InkBookUrlResolveResult.Success -> {
                            showAddUrlSheet = false
                            onOpenDetail(result.book)
                        }
                        is InkBookUrlResolveResult.Failure -> {
                            urlAddError = result.message
                            urlNeedSource = result.needEnableSource
                        }
                    }
                }
            },
            onOpenBookSources = onOpenBookSources,
        )
    }

    actionBook?.let { book ->
        ModalBottomSheet(
            onDismissRequest = { actionBook = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
            contentColor = colors.ink,
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InkBookCover(
                        coverUrl = book.getDisplayCover(),
                        title = book.name,
                        author = book.author,
                        cornerRadius = 4.dp,
                        modifier = Modifier.size(width = 40.dp, height = 54.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.name,
                            color = colors.ink,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${book.author} · ${formatProgressText(book)}",
                            color = colors.inkSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.line)
                InkListRow(
                    title = "继续阅读",
                    leading = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.MenuBook,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = {
                        actionBook = null
                        context.startActivityForBook(book)
                    },
                )
                InkListRow(
                    title = "书籍详情",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = {
                        actionBook = null
                        onOpenDetail(book)
                    },
                )
                InkListRow(
                    title = if (book.order < 0) "取消置顶" else "置顶书籍",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = {
                        actionBook = null
                        viewModel.togglePin(book)
                    },
                )
                InkListRow(
                    title = "移出书架",
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    showDivider = false,
                    onClick = {
                        actionBook = null
                        confirmRemoveBook = book
                    },
                )
            }
        }
    }

    confirmRemoveBook?.let { book ->
        AlertDialog(
            onDismissRequest = { confirmRemoveBook = null },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.inkSecondary,
            title = { Text("移出书架", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("确定要将《${book.name}》从书架移出吗？", fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemoveBook = null
                        viewModel.removeBook(book)
                    },
                ) {
                    Text("移出", color = colors.ink, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveBook = null }) {
                    Text("取消", color = colors.inkSecondary)
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StudyStageShelf(
    books: List<Book>,
    gridBooks: List<Book>,
    showStageCard: Boolean,
    continueBook: Book?,
    selectedFilter: ShelfFilter,
    filterEntries: List<ShelfFilterEntry>,
    onSelectFilter: (ShelfFilter) -> Unit,
    onOpenBook: (Book) -> Unit,
    onLongPressBook: (Book) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            bottom = 100.dp + WindowInsets.navigationBars.asPaddingValues()
                .calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (showStageCard && continueBook != null) {
            item(span = { GridItemSpan(3) }) {
                StudyStageCard(
                    book = continueBook,
                    onClick = { onOpenBook(continueBook) },
                )
            }
        }
        if (gridBooks.isNotEmpty() || selectedFilter !is ShelfFilter.All) {
            item(span = { GridItemSpan(3) }) {
                ShelfSectionHeader(
                    count = gridBooks.size,
                    selectedFilter = selectedFilter,
                    filterEntries = filterEntries,
                    onSelectFilter = onSelectFilter,
                )
            }
        }
        if (books.isEmpty()) {
            item(span = { GridItemSpan(3) }) {
                InkEmptyState(
                    title = "该分组暂无书籍",
                    subtitle = "切换其他分组看看，或把书籍加入当前分组",
                    actionLabel = "查看全部",
                    onAction = { onSelectFilter(ShelfFilter.All) },
                )
            }
        } else {
            items(gridBooks, key = { it.bookUrl }) { book ->
                GridBookItem(
                    book = book,
                    onClick = { onOpenBook(book) },
                    onLongClick = { onLongPressBook(book) },
                )
            }
        }
    }
}

@Composable
private fun ShelfSectionHeader(
    count: Int,
    selectedFilter: ShelfFilter,
    filterEntries: List<ShelfFilterEntry>,
    onSelectFilter: (ShelfFilter) -> Unit,
) {
    val colors = InkTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "书架藏书 ($count)",
            color = colors.ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(12.dp))
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(filterEntries) { entry ->
                val selected = entry.isSelected(selectedFilter)
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { onSelectFilter(entry.filter) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = entry.label,
                        color = if (selected) colors.accent else colors.inkSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun StudyStageCard(
    book: Book,
    onClick: () -> Unit,
) {
    val colors = InkTheme.colors
    val shape = RoundedCornerShape(22.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        shadowElevation = colors.cardElevation,
        border = if (colors.family == InkThemeFamily.GALLERY) {
            null
        } else {
            BorderStroke(0.5.dp, colors.line.copy(alpha = 0.7f))
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(onClick = onClick)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            InkBookCover(
                coverUrl = book.getDisplayCover(),
                title = book.name,
                author = book.author,
                cornerRadius = 8.dp,
                modifier = Modifier.size(width = 86.dp, height = 120.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stageProgressLabel(book),
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accentSoft)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = book.name,
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontFamily = InkTheme.serifFont,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = book.durChapterTitle?.takeIf { it.isNotBlank() } ?: book.author,
                    color = colors.inkSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(10.dp))
                InkProgressBar(
                    fraction = bookProgressFraction(book),
                    height = 3.dp,
                )
                Spacer(modifier = Modifier.height(10.dp))
                val buttonBg = if (colors.useTonalPrimary) colors.accentSoft else colors.accent
                val buttonText = if (colors.useTonalPrimary) colors.accent else colors.inkOnSolid
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(CircleShape)
                        .background(buttonBg)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "继续阅读 →",
                        color = buttonText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridBookItem(
    book: Book,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = InkTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        InkBookCover(
            coverUrl = book.getDisplayCover(),
            title = book.name,
            author = book.author,
            showDot = book.lastCheckCount > 0,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.73f),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = book.name,
            color = colors.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(6.dp))
        InkProgressBar(
            fraction = bookProgressFraction(book),
            height = 2.5.dp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedShelfContent(
    books: List<Book>,
    continueBook: Book?,
    selectedFilter: ShelfFilter,
    filterEntries: List<ShelfFilterEntry>,
    onSelectFilter: (ShelfFilter) -> Unit,
    onOpenBook: (Book) -> Unit,
    onLongPressBook: (Book) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        FeedShelfTabs(
            selectedFilter = selectedFilter,
            filterEntries = filterEntries,
            onSelectFilter = onSelectFilter,
        )
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 12.dp,
                bottom = 100.dp + WindowInsets.navigationBars.asPaddingValues()
                    .calculateBottomPadding(),
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (books.isEmpty()) {
                item {
                    InkEmptyState(
                        title = "该分组暂无书籍",
                        subtitle = "切换其他分组看看，或把书籍加入当前分组",
                        actionLabel = "查看全部",
                        onAction = { onSelectFilter(ShelfFilter.All) },
                    )
                }
            } else {
                items(books, key = { it.bookUrl }) { book ->
                    FeedBookCard(
                        book = book,
                        isRecentlyRead = continueBook?.bookUrl == book.bookUrl,
                        onClick = { onOpenBook(book) },
                        onLongClick = { onLongPressBook(book) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedShelfTabs(
    selectedFilter: ShelfFilter,
    filterEntries: List<ShelfFilterEntry>,
    onSelectFilter: (ShelfFilter) -> Unit,
) {
    val colors = InkTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(filterEntries) { entry ->
                val selected = entry.isSelected(selectedFilter)
                val textColor by animateColorAsState(
                    targetValue = if (selected) colors.accent else colors.inkSecondary,
                    label = "shelfTabText",
                )
                val indicatorColor by animateColorAsState(
                    targetValue = if (selected) colors.accent else colors.accent.copy(alpha = 0f),
                    label = "shelfTabIndicator",
                )
                val indicatorWidth by animateDpAsState(
                    targetValue = if (selected) 18.dp else 0.dp,
                    animationSpec = tween(200),
                    label = "shelfTabWidth",
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { onSelectFilter(entry.filter) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = entry.label,
                            color = textColor,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .width(indicatorWidth)
                                .height(2.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(indicatorColor),
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedBookCard(
    book: Book,
    isRecentlyRead: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = InkTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        shadowElevation = colors.cardElevation,
        border = if (colors.family == InkThemeFamily.GALLERY) {
            null
        } else {
            BorderStroke(0.5.dp, colors.line.copy(alpha = 0.7f))
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            InkBookCover(
                coverUrl = book.getDisplayCover(),
                title = book.name,
                author = book.author,
                showDot = book.lastCheckCount > 0,
                cornerRadius = 6.dp,
                modifier = Modifier.size(width = 60.dp, height = 84.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = book.name,
                        color = colors.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (isRecentlyRead) {
                        Text(
                            text = "最近在读",
                            color = colors.accent,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.accentSoft)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = book.durChapterTitle?.takeIf { it.isNotBlank() } ?: "尚未开始阅读",
                    color = colors.inkSecondary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val remaining = remainingChapters(book)
                    Text(
                        text = if (remaining > 0) {
                            "${book.author} · 剩 $remaining 章"
                        } else {
                            book.author
                        },
                        color = colors.inkTertiary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatProgressText(book),
                        color = colors.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                InkProgressBar(
                    fraction = bookProgressFraction(book),
                    height = 3.dp,
                )
            }
        }
    }
}

@Composable
private fun InkProgressBar(
    fraction: Float,
    height: Dp,
) {
    val colors = InkTheme.colors
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(colors.line),
    ) {
        val safeFraction = fraction.coerceIn(0f, 1f)
        if (safeFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(safeFraction)
                    .height(height)
                    .clip(shape)
                    .background(colors.accent),
            )
        }
    }
}

private fun remainingChapters(book: Book): Int {
    if (book.totalChapterNum <= 0) return 0
    return (book.totalChapterNum - (book.durChapterIndex + 1)).coerceAtLeast(0)
}

private fun bookProgressFraction(book: Book): Float {
    if (book.durChapterIndex <= 0 && book.durChapterTime <= 0L) return 0f
    val total = book.totalChapterNum
    if (total <= 0) return 0f
    return ((book.durChapterIndex + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

private fun stageProgressLabel(book: Book): String {
    val total = book.totalChapterNum
    if (total <= 0) {
        val chapter = book.durChapterIndex + 1
        return "正在精读 · 第 $chapter 章"
    }
    val percent = (((book.durChapterIndex + 1).toFloat() / total.toFloat()) * 100f)
        .roundToInt()
        .coerceIn(1, 100)
    return "正在精读 · $percent%"
}

private fun formatProgressText(book: Book): String {
    if (book.durChapterIndex <= 0 && book.durChapterTime <= 0L) {
        return "未开始"
    }
    val total = book.totalChapterNum
    if (total <= 0) {
        return if (book.durChapterIndex == 0) "第 1 章" else "第 ${book.durChapterIndex + 1} 章"
    }
    if (book.durChapterIndex + 1 >= total) {
        return "已读完"
    }
    val percent = (((book.durChapterIndex + 1).toFloat() / total.toFloat()) * 100f)
        .roundToInt()
        .coerceIn(1, 99)
    return "已读 $percent%"
}

@Composable
private fun ColdStartOnboardingCard(
    onImportLocal: () -> Unit,
    onOpenBookSources: () -> Unit,
    onOpenBackup: () -> Unit,
) {
    val colors = InkTheme.colors
    InkCardGroup(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
        ) {
            Text(
                text = "欢迎使用 InkPaper",
                color = colors.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "当前尚未启用任何在线书源。你可以直接导入本地书籍，或添加外部书源订阅 / 连接 WebDAV 恢复个人配置。",
                color = colors.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(modifier = Modifier.height(14.dp))
            InkListRow(
                title = "导入本地 TXT / EPUB",
                onClick = onImportLocal,
            )
            InkListRow(
                title = "添加或管理书源订阅",
                onClick = onOpenBookSources,
            )
            InkListRow(
                title = "从 WebDAV 恢复配置与书源",
                showDivider = false,
                onClick = onOpenBackup,
            )
        }
    }
}
