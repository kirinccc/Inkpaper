package io.legado.app.inkpaper.ui.studio

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.isLocal
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkFilterChip
import io.legado.app.inkpaper.design.InkSubTopBar
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezePackManager
import io.legado.app.inkpaper.tts.BreezeStudioClient
import io.legado.app.inkpaper.tts.BreezeStudioTaskCoordinator
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.inkpaper.tts.ChapterSyncBadge
import io.legado.app.inkpaper.tts.SelectableChapterRef
import io.legado.app.inkpaper.tts.StudioChapterStatus
import io.legado.app.inkpaper.tts.isAlreadyHandledForPush
import io.legado.app.inkpaper.tts.resolveChapterBadges
import io.legado.app.inkpaper.tts.selectChapterRangeByDisplayOrder
import io.legado.app.inkpaper.tts.selectChapterRangeByIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private fun buildOrdinalByIndex(chapters: List<BookChapter>): Map<Int, Int> {
    val ordinals = LinkedHashMap<Int, Int>()
    var ordinal = 0
    for (chapter in chapters) {
        if (!chapter.isVolume) {
            ordinal++
            ordinals[chapter.index] = ordinal
        }
    }
    return ordinals
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun InkStudioChapterPickerDialog(
    book: Book,
    initialFocusChapterIndex: Int,
    onDismiss: () -> Unit,
) {
    val colors = InkTheme.colors
    val bookHash = remember(book.bookUrl) { BreezeContentDigest.bookHash(book.bookUrl) }

    var reloadTick by remember(book.bookUrl) { mutableIntStateOf(0) }
    var isLoading by remember(book.bookUrl) { mutableStateOf(true) }
    var loadError by remember(book.bookUrl) { mutableStateOf<String?>(null) }
    var chapters by remember(book.bookUrl) { mutableStateOf<List<BookChapter>>(emptyList()) }
    var badges by remember(book.bookUrl) {
        mutableStateOf<Map<Int, ChapterSyncBadge>>(emptyMap())
    }
    var selectedIndices by remember(book.bookUrl) { mutableStateOf<Set<Int>>(emptySet()) }
    var skipHandled by remember(book.bookUrl) { mutableStateOf(true) }
    var showRangeBar by remember(book.bookUrl) { mutableStateOf(false) }
    var searchQuery by remember(book.bookUrl) { mutableStateOf("") }
    var reverseOrder by remember(book.bookUrl) { mutableStateOf(false) }
    var rangeAnchorIndex by remember(book.bookUrl) { mutableStateOf<Int?>(null) }
    var startInput by remember(book.bookUrl) { mutableStateOf("") }
    var endInput by remember(book.bookUrl) { mutableStateOf("") }
    var startInputInitialized by remember(book.bookUrl) { mutableStateOf(false) }

    val taskState by BreezeStudioTaskCoordinator.state.collectAsStateWithLifecycle()

    LaunchedEffect(book.bookUrl, reloadTick) {
        isLoading = true
        loadError = null
        try {
            coroutineScope {
                val tocDeferred = async { BreezePackManager.ensureBookChaptersLoaded(book) }
                val localDeferred = async(Dispatchers.IO) {
                    BreezeChapterPackStore.instance.listBookPacks(bookHash)
                        .map { it.chapterIndex }
                        .toSet()
                }
                val remoteDeferred = async(Dispatchers.IO) {
                    if (BreezeTtsConfig.hasStudioUrl()) {
                        BreezeStudioClient.getBookChaptersStatus(bookHash, fastProbe = true)
                            .getOrNull()
                            .orEmpty()
                    } else {
                        emptyList<StudioChapterStatus>()
                    }
                }
                val tocResult = tocDeferred.await()
                val localCachedIndices = localDeferred.await()
                val remoteStatuses = remoteDeferred.await()
                tocResult.onSuccess { toc ->
                    chapters = toc
                    badges = resolveChapterBadges(
                        chapterIndices = toc.filter { !it.isVolume }.map { it.index },
                        localCachedChapterIndices = localCachedIndices,
                        remoteStatuses = remoteStatuses,
                    )
                    if (!startInputInitialized) {
                        startInputInitialized = true
                        startInput = (buildOrdinalByIndex(toc)[initialFocusChapterIndex] ?: 1)
                            .toString()
                    }
                }.onFailure { error ->
                    chapters = emptyList()
                    badges = emptyMap()
                    loadError = error.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "无法加载章节目录"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            chapters = emptyList()
            badges = emptyMap()
            loadError = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "无法加载章节目录"
        } finally {
            isLoading = false
        }
    }

    val selectableRefs = remember(chapters) {
        chapters.map { SelectableChapterRef(it.index, it.isVolume) }
    }
    val ordinalByIndex = remember(chapters) { buildOrdinalByIndex(chapters) }
    val filteredChapters = remember(chapters, searchQuery, reverseOrder) {
        val base = if (searchQuery.isBlank()) {
            chapters
        } else {
            chapters.filter { it.title.contains(searchQuery, ignoreCase = true) }
        }
        if (reverseOrder) base.reversed() else base
    }
    val listState = rememberLazyListState()
    var autoScrollDone by remember(book.bookUrl, reloadTick) { mutableStateOf(false) }

    LaunchedEffect(chapters, searchQuery, reverseOrder, isLoading) {
        if (!isLoading && !autoScrollDone && searchQuery.isBlank() && chapters.isNotEmpty()) {
            val target = filteredChapters.indexOfFirst {
                !it.isVolume && it.index == initialFocusChapterIndex
            }
            if (target >= 0) {
                listState.scrollToItem((target - 3).coerceAtLeast(0))
            }
            autoScrollDone = true
        }
    }

    fun toggleChapter(index: Int) {
        selectedIndices = if (index in selectedIndices) {
            selectedIndices - index
        } else {
            selectedIndices + index
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = colors.bg) {
            Column(modifier = Modifier.fillMaxSize()) {
                InkSubTopBar(
                    title = book.name,
                    onBack = onDismiss,
                    actions = {
                        Text(
                            text = "已选 ${selectedIndices.size} 章",
                            color = colors.inkSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.chip)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "搜索章节",
                                    color = colors.inkSecondary,
                                    fontSize = 13.sp,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.ink, fontSize = 13.sp),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "清空",
                                tint = colors.inkSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { searchQuery = "" },
                            )
                        }
                    }
                    IconButton(onClick = { reverseOrder = !reverseOrder }) {
                        Icon(
                            imageVector = Icons.Outlined.SwapVert,
                            contentDescription = "倒序",
                            tint = if (reverseOrder) colors.ink else colors.inkSecondary,
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InkFilterChip(
                        text = "跳过已合成",
                        selected = skipHandled,
                        onClick = { skipHandled = !skipHandled },
                    )
                    InkFilterChip(
                        text = "区间快选",
                        selected = showRangeBar,
                        onClick = { showRangeBar = !showRangeBar },
                    )
                    InkFilterChip(
                        text = "全选当前",
                        selected = false,
                        onClick = {
                            val targets = filteredChapters
                                .filter { !it.isVolume }
                                .filter {
                                    !skipHandled ||
                                        badges[it.index]?.isAlreadyHandledForPush() != true
                                }
                                .map { it.index }
                            val allSelected = targets.isNotEmpty() &&
                                targets.all { it in selectedIndices }
                            selectedIndices = if (allSelected) {
                                selectedIndices - targets.toSet()
                            } else {
                                selectedIndices + targets
                            }
                        },
                    )
                    InkFilterChip(
                        text = "清空",
                        selected = false,
                        onClick = {
                            selectedIndices = emptySet()
                            rangeAnchorIndex = null
                        },
                    )
                }

                if (showRangeBar) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = startInput,
                                onValueChange = { value ->
                                    startInput = value.filter { it.isDigit() }
                                },
                                label = { Text("起") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = endInput,
                                onValueChange = { value ->
                                    endInput = value.filter { it.isDigit() }
                                },
                                label = { Text("止") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            onClick = {
                                val startOrdinal = startInput.toIntOrNull()
                                    ?: ordinalByIndex[initialFocusChapterIndex]
                                    ?: 1
                                val endOrdinal = endInput.toIntOrNull() ?: startOrdinal
                                selectedIndices = selectedIndices + selectChapterRangeByDisplayOrder(
                                    chapters = selectableRefs,
                                    startOrdinal = startOrdinal,
                                    endOrdinal = endOrdinal,
                                    skipHandled = skipHandled,
                                    badges = badges,
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.ink,
                                contentColor = colors.inkOnSolid,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("选中区间", fontSize = 13.sp)
                        }
                    }
                }

                val anchorIndex = rangeAnchorIndex
                if (anchorIndex != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "已设起点（第 " +
                                "${ordinalByIndex[anchorIndex] ?: (anchorIndex + 1)} 章），" +
                                "再长按一章即可连选区间",
                            color = colors.inkSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { rangeAnchorIndex = null }) {
                            Text("取消", color = colors.inkSecondary, fontSize = 12.sp)
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.line)

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = colors.ink)
                    }
                } else if (loadError != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        InkEmptyState(
                            title = "目录加载失败",
                            subtitle = loadError ?: "无法加载章节目录",
                            actionLabel = "重新加载目录",
                            onAction = { reloadTick++ },
                        )
                    }
                } else if (filteredChapters.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        InkEmptyState(
                            title = if (chapters.isEmpty()) "暂无目录" else "未找到匹配章节",
                            subtitle = if (chapters.isEmpty()) {
                                "请先刷新或加载章节目录"
                            } else {
                                "换个关键词试试"
                            },
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(filteredChapters, key = { "${it.index}_${it.url}" }) { chapter ->
                            if (chapter.isVolume) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceSubtle)
                                        .padding(horizontal = 20.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = chapter.title,
                                        color = colors.inkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = { toggleChapter(chapter.index) },
                                            onLongClick = {
                                                val anchor = rangeAnchorIndex
                                                if (anchor == null) {
                                                    rangeAnchorIndex = chapter.index
                                                } else {
                                                    selectedIndices = selectedIndices +
                                                        selectChapterRangeByIndex(
                                                            chapters = selectableRefs,
                                                            anchorStartIndex = anchor,
                                                            anchorEndIndex = chapter.index,
                                                            skipHandled = skipHandled,
                                                            badges = badges,
                                                        )
                                                    rangeAnchorIndex = null
                                                }
                                            },
                                        )
                                        .padding(start = 8.dp, end = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Checkbox(
                                        checked = chapter.index in selectedIndices,
                                        onCheckedChange = { checked ->
                                            selectedIndices = if (checked) {
                                                selectedIndices + chapter.index
                                            } else {
                                                selectedIndices - chapter.index
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = colors.ink,
                                            uncheckedColor = colors.inkSecondary,
                                            checkmarkColor = colors.inkOnSolid,
                                        ),
                                    )
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (chapter.index == initialFocusChapterIndex) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.ink),
                                            )
                                        }
                                        Text(
                                            text = "${ordinalByIndex[chapter.index] ?: 0}.",
                                            color = colors.inkTertiary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = chapter.title,
                                            color = colors.ink,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    ChapterSyncBadgePill(badge = badges[chapter.index])
                                }
                            }
                        }
                    }
                }

                Surface(color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.line)
                        Column(
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (selectedIndices.size > 30 && !book.isLocal) {
                                Text(
                                    text = "已选 ${selectedIndices.size} 章，拉取未缓存正文约需 " +
                                        "${(selectedIndices.size * 0.7).toInt().coerceAtLeast(1)} 秒，" +
                                        "推送将在后台继续",
                                    color = colors.inkSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Button(
                                onClick = {
                                    val chosen = chapters
                                        .filter { !it.isVolume && it.index in selectedIndices }
                                        .sortedBy { it.index }
                                    BreezeStudioTaskCoordinator.startPushSelectedChapters(
                                        book = book,
                                        chapters = chosen,
                                        skipRemoteHandled = skipHandled,
                                    )
                                    onDismiss()
                                },
                                enabled = selectedIndices.isNotEmpty() && !taskState.isRunning,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.ink,
                                    contentColor = colors.inkOnSolid,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "开始后台推送（${selectedIndices.size} 章）",
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterSyncBadgePill(badge: ChapterSyncBadge?) {
    val text = when (badge) {
        ChapterSyncBadge.LOCAL_CACHED -> "本地已缓存"
        ChapterSyncBadge.PC_READY -> "PC 已合成"
        ChapterSyncBadge.PC_SYNTHESIZING -> "合成中"
        ChapterSyncBadge.PC_FAILED -> "失败"
        ChapterSyncBadge.NONE, null -> return
    }
    val colors = InkTheme.colors
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.chip)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = colors.inkSecondary,
            fontSize = 9.5.sp,
            maxLines = 1,
        )
    }
}
