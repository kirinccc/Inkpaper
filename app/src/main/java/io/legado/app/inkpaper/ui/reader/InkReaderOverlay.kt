package io.legado.app.inkpaper.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.constant.PageAnim
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookHighlight
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.HighlightStyle
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.font.BuiltinFonts
import io.legado.app.inkpaper.design.InkFilterChip
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkSegmentedControl
import io.legado.app.inkpaper.design.InkSwitch
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezePlaybackState
import io.legado.app.inkpaper.tts.BreezePlaybackTracker
import io.legado.app.model.ReadBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

sealed interface InkSelectionActionState {
    data class NewSelection(
        val text: String,
        val anchorX: Float,
        val anchorY: Float,
        val leftCursorBottomY: Float,
        val rightCursorBottomY: Float,
    ) : InkSelectionActionState

    data class ExistingHighlight(
        val highlight: BookHighlight,
        val anchorX: Float,
        val anchorY: Float,
    ) : InkSelectionActionState
}

data class InkReaderOverlayState(
    val visible: Boolean = false,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val chapterIndex: Int = 0,
    val totalChapters: Int = 1,
    val isNight: Boolean = false,
    val showQuickSettings: Boolean = false,
    val showMoreActions: Boolean = false,
    val showTocSheet: Boolean = false,
    val showChangeSourceSheet: Boolean = false,
    val showReadAloudSheet: Boolean = false,
    val showMoreTypographySheet: Boolean = false,
    val brightnessAuto: Boolean = true,
    val brightness: Float = 0.5f,
    val pageAnim: Int = ReadBookConfig.pageAnim,
    val paragraphMode: Boolean = false,
    val bookmarkDraft: Bookmark? = null,
    val bookmarkIsExisting: Boolean = false,
    val selectionAction: InkSelectionActionState? = null,
    val editingHighlightNote: BookHighlight? = null,
) {
    val hasAnyVisibleLayer: Boolean
        get() = visible || showQuickSettings || showMoreActions ||
            showTocSheet || showChangeSourceSheet || showReadAloudSheet || showMoreTypographySheet ||
            bookmarkDraft != null || selectionAction != null || editingHighlightNote != null
}

interface InkReaderActions {
    fun onDismiss()
    fun onBack()
    fun onToggleBookmark()
    fun onPrevChapter()
    fun onNextChapter()
    fun onSeekChapter(index: Int)
    fun onOpenToc()
    fun onCloseToc()
    fun onSelectTocChapter(index: Int)
    fun onSelectBookmark(bookmark: Bookmark)
    fun onSelectHighlight(highlight: BookHighlight)
    fun onOpenAloud()
    fun onCloseReadAloud()
    fun onOpenReaderMenuFromAloud()
    fun onBackToSpeechPosition()
    fun onToggleNight()
    fun onOpenQuickSettings()
    fun onCloseQuickSettings()
    fun onOpenMoreActions()
    fun onCloseMoreActions()
    fun onOpenChangeSource()
    fun onCloseChangeSource()
    fun onSwitchSource(source: BookSource, book: Book, toc: List<BookChapter>)
    fun onOpenSearchContent()
    fun onRefreshChapter()
    fun onToggleAutoPage()
    fun onOpenBookDetail()
    fun onOpenMoreTypography()
    fun onCloseMoreTypography()
    fun onParagraphModeChanged(enabled: Boolean)
    fun onOpenLegacyMoreConfig()
    fun onTypographyChanged()
    fun onBackgroundChanged(bgHex: String, textHex: String, darkStatusIcon: Boolean)
    fun onPageAnimChanged(anim: Int)
    fun onBrightnessChanged(auto: Boolean, value: Float)
    fun onCloseBookmarkSheet()
    fun onSaveBookmark(bookmark: Bookmark)
    fun onDeleteBookmark(bookmark: Bookmark)
    fun onSelectionCreateHighlight()
    fun onSelectionCreateNote()
    fun onSelectionCopy(text: String)
    fun onSelectionSearch(text: String)
    fun onSelectionDict(text: String)
    fun onHighlightChangeStyle(highlight: BookHighlight, style: HighlightStyle)
    fun onHighlightOpenNote(highlight: BookHighlight)
    fun onHighlightDelete(highlight: BookHighlight)
    fun onDismissSelectionAction()
    fun onCloseHighlightNoteSheet()
    fun onSaveHighlightNote(highlight: BookHighlight, style: HighlightStyle)
}

private data class PaperBgPreset(
    val label: String,
    val bgHex: String,
    val textHex: String,
    val darkStatusIcon: Boolean,
)

private val paperBgPresets = listOf(
    PaperBgPreset("暖宣纸", "#F5F1E8", "#2A2520", true),
    PaperBgPreset("画廊白", "#FFFFFF", "#16191D", true),
    PaperBgPreset("旧书茶纸", "#EFECE3", "#322F29", true),
    PaperBgPreset("暖墨夜", "#161412", "#E5DFD5", false),
    PaperBgPreset("纯黑", "#000000", "#BDBBB4", false),
)

/**
 * 翻页动画值到快速设置面板下标（仿真/覆盖/滑动/滚动）的映射。
 */
internal fun pageAnimToSegmentIndex(pageAnim: Int): Int = when (pageAnim) {
    PageAnim.coverPageAnim -> 1
    PageAnim.slidePageAnim -> 2
    PageAnim.scrollPageAnim -> 3
    else -> 0
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkReaderOverlay(
    state: InkReaderOverlayState,
    actions: InkReaderActions,
) {
    val colors = InkTheme.colors
    val serifFont = InkTheme.serifFont
    val currentBook = ReadBook.book
    val chapterTitles by produceState(
        initialValue = emptyList<String>(),
        currentBook?.bookUrl,
        state.totalChapters,
    ) {
        if (state.visible && currentBook != null) {
            value = withContext(Dispatchers.IO) {
                appDb.bookChapterDao.getChapterList(currentBook.bookUrl).map { it.title }
            }
        }
    }
    var keepTocAlive by remember { mutableStateOf(state.showTocSheet) }
    LaunchedEffect(state.showTocSheet) {
        if (state.showTocSheet) {
            keepTocAlive = true
        } else {
            kotlinx.coroutines.delay(260)
            keepTocAlive = false
        }
    }

    AnimatedVisibility(
        visible = state.visible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = actions::onDismiss,
                ),
        ) {
            AnimatedVisibility(
                visible = state.visible,
                enter = slideInVertically { -it / 2 } + fadeIn(),
                exit = slideOutVertically { -it / 2 } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surface,
                    border = BorderStroke(0.5.dp, colors.line),
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = actions::onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "返回",
                                tint = colors.ink,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                        ) {
                            Text(
                                text = state.bookTitle.ifBlank { "阅读" },
                                color = colors.ink,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.chapterTitle.isNotBlank()) {
                                Text(
                                    text = state.chapterTitle,
                                    color = colors.inkSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = actions::onToggleBookmark) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkBorder,
                                contentDescription = "书签",
                                tint = colors.ink,
                            )
                        }
                        IconButton(onClick = actions::onOpenMoreActions) {
                            Icon(
                                imageVector = Icons.Outlined.MoreHoriz,
                                contentDescription = "更多",
                                tint = colors.ink,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = state.visible,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val maxIndex = (state.totalChapters - 1).coerceAtLeast(1)
                    var sliderPos by remember(state.chapterIndex, state.totalChapters) {
                        mutableFloatStateOf(state.chapterIndex.coerceIn(0, maxIndex).toFloat())
                    }
                    var isDraggingChapterSlider by remember(state.visible) { mutableStateOf(false) }
                    AnimatedVisibility(
                        visible = isDraggingChapterSlider,
                        enter = fadeIn(tween(120)),
                        exit = fadeOut(tween(150)),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = colors.surface,
                            shadowElevation = 6.dp,
                            border = BorderStroke(0.5.dp, colors.line),
                        ) {
                            val targetIdx = sliderPos.roundToInt()
                            Text(
                                text = chapterTitles.getOrNull(targetIdx)?.takeIf { it.isNotBlank() }
                                    ?: "第 ${targetIdx + 1} / ${state.totalChapters} 章",
                                color = colors.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surface,
                        border = BorderStroke(0.5.dp, colors.line),
                        shadowElevation = 2.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = actions::onPrevChapter),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "上一章",
                                        color = colors.inkSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                                Slider(
                                    value = sliderPos,
                                    onValueChange = {
                                        sliderPos = it
                                        isDraggingChapterSlider = true
                                    },
                                    onValueChangeFinished = {
                                        isDraggingChapterSlider = false
                                        actions.onSeekChapter(sliderPos.roundToInt())
                                    },
                                    valueRange = 0f..maxIndex.toFloat(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.ink,
                                        activeTrackColor = colors.ink,
                                        inactiveTrackColor = colors.line,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = actions::onNextChapter),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "下一章",
                                        color = colors.inkSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.line,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                DockToolButton(
                                    icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                    label = "目录",
                                    onClick = actions::onOpenToc,
                                    modifier = Modifier.weight(1f),
                                )
                                DockToolButton(
                                    icon = Icons.Outlined.Headphones,
                                    label = "听书",
                                    onClick = actions::onOpenAloud,
                                    modifier = Modifier.weight(1f),
                                )
                                DockToolButton(
                                    icon = if (state.isNight) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                    label = if (state.isNight) "日间" else "夜间",
                                    onClick = actions::onToggleNight,
                                    modifier = Modifier.weight(1f),
                                )
                                DockToolButton(
                                    icon = Icons.Outlined.Tune,
                                    label = "设置",
                                    onClick = actions::onOpenQuickSettings,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    state.selectionAction?.let { action ->
        var appliedFill by remember(action) {
            mutableIntStateOf(
                when (action) {
                    is InkSelectionActionState.NewSelection -> 0
                    is InkSelectionActionState.ExistingHighlight ->
                        action.highlight.styleObj().fill.takeIf { it != 0 }
                            ?: INK_DEFAULT_HIGHLIGHT_FILL
                },
            )
        }
        var showSelectionColorPicker by remember(action) { mutableStateOf(false) }
        // 全屏透明容器: 无背景色、无 clickable、无 pointerInput,
        // 空白区域 100% 透传给下层 ReadView 与左右选字游标。
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val statusBarTopPx = WindowInsets.statusBars.getTop(density)
            val navigationBottomPx = WindowInsets.navigationBars.getBottom(density)
            val containerWidthPx = constraints.maxWidth
            val containerHeightPx = constraints.maxHeight
            var barSize by remember(action) { mutableStateOf(IntSize.Zero) }
            val anchorX = when (action) {
                is InkSelectionActionState.NewSelection -> action.anchorX
                is InkSelectionActionState.ExistingHighlight -> action.anchorX
            }
            val anchorY = when (action) {
                is InkSelectionActionState.NewSelection -> action.anchorY
                is InkSelectionActionState.ExistingHighlight -> action.anchorY
            }
            val marginPx = with(density) { 12.dp.toPx() }
            val gapPx = with(density) { 16.dp.toPx() }
            val barWidth = barSize.width.coerceAtLeast(1)
            val x = (anchorX - barWidth / 2f)
                .coerceIn(marginPx, (containerWidthPx - barWidth - marginPx).coerceAtLeast(marginPx))
            val aboveY = anchorY - barSize.height - gapPx
            val belowY = when (action) {
                is InkSelectionActionState.NewSelection ->
                    maxOf(action.leftCursorBottomY, action.rightCursorBottomY, action.anchorY) +
                        with(density) { 18.dp.toPx() }
                is InkSelectionActionState.ExistingHighlight ->
                    action.anchorY + with(density) { 24.dp.toPx() }
            }
            val minY = statusBarTopPx + marginPx
            val preferredY = if (barSize.height > 0 && aboveY < minY) {
                belowY
            } else {
                aboveY
            }
            val maxY = (containerHeightPx - navigationBottomPx - barSize.height - marginPx)
                .coerceAtLeast(minY)
            val y = preferredY.coerceIn(minY, maxY)
            Box(
                modifier = Modifier
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .onSizeChanged { barSize = it },
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    shadowElevation = 8.dp,
                    border = BorderStroke(0.5.dp, colors.line),
                ) {
                    when (action) {
                        is InkSelectionActionState.NewSelection -> Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            InkSelectionActionBarItem(
                                label = "划线",
                                accent = true,
                                onClick = actions::onSelectionCreateHighlight,
                            )
                            InkSelectionActionBarItem(
                                label = "写笔记",
                                onClick = actions::onSelectionCreateNote,
                            )
                            InkSelectionActionBarItem(
                                label = "复制",
                                onClick = { actions.onSelectionCopy(action.text) },
                            )
                            InkSelectionActionBarItem(
                                label = "搜书",
                                onClick = { actions.onSelectionSearch(action.text) },
                            )
                            InkSelectionActionBarItem(
                                label = "词典",
                                onClick = { actions.onSelectionDict(action.text) },
                            )
                        }

                        is InkSelectionActionState.ExistingHighlight -> Column(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                InkHighlightPresetColorRow(
                                    selectedFill = appliedFill,
                                    isNight = state.isNight,
                                    onSelect = { fill ->
                                        appliedFill = fill
                                        actions.onHighlightChangeStyle(
                                            action.highlight,
                                            inkHighlightStyle(fill),
                                        )
                                    },
                                    onOpenPicker = { showSelectionColorPicker = true },
                                )
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = actions::onDismissSelectionAction),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "关闭",
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                InkSelectionActionBarItem(
                                    label = if (action.highlight.note.isBlank()) "写笔记" else "编辑",
                                    onClick = { actions.onHighlightOpenNote(action.highlight) },
                                )
                                InkSelectionActionBarItem(
                                    label = "复制",
                                    onClick = { actions.onSelectionCopy(action.highlight.bookText) },
                                )
                                InkSelectionActionBarItem(
                                    label = "删除",
                                    accent = true,
                                    onClick = { actions.onHighlightDelete(action.highlight) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showSelectionColorPicker && action is InkSelectionActionState.ExistingHighlight) {
            InkHighlightColorPickerSheet(
                initialColor = appliedFill,
                onDismiss = { showSelectionColorPicker = false },
                onApply = { fill ->
                    appliedFill = fill
                    showSelectionColorPicker = false
                    actions.onHighlightChangeStyle(action.highlight, inkHighlightStyle(fill))
                },
            )
        }
    }

    if (state.showQuickSettings) {
        ModalBottomSheet(
            onDismissRequest = actions::onCloseQuickSettings,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
            contentColor = colors.ink,
            scrimColor = Color.Transparent,
            dragHandle = {
                Column {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.line)
                    BottomSheetDefaults.DragHandle(color = colors.line)
                }
            },
        ) {
            var textSize by remember(state.showQuickSettings) {
                mutableIntStateOf(ReadBookConfig.textSize.coerceIn(12, 38))
            }
            var selectedFont by remember(state.showQuickSettings) {
                mutableIntStateOf(
                    when {
                        BuiltinFonts.isBuiltin(ReadBookConfig.textFont) -> 2
                        AppConfig.systemTypefaces == 1 -> 1
                        else -> 0
                    },
                )
            }
            var selectedBgHex by remember(state.showQuickSettings) {
                mutableStateOf(ReadBookConfig.durConfig.curBgStr())
            }
            var selectedPageAnim by remember(state.showQuickSettings, state.pageAnim) {
                mutableIntStateOf(pageAnimToSegmentIndex(state.pageAnim))
            }
            var spacingIndex by remember(state.showQuickSettings) {
                mutableIntStateOf(
                    when {
                        ReadBookConfig.lineSpacingExtra <= 6 -> 0
                        ReadBookConfig.lineSpacingExtra >= 14 -> 2
                        else -> 1
                    },
                )
            }
            var brightnessAuto by remember(state.showQuickSettings) {
                mutableStateOf(state.brightnessAuto)
            }
            var brightnessVal by remember(state.showQuickSettings) {
                mutableFloatStateOf(state.brightness)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // 字号
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("字号", color = colors.inkSecondary, fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable {
                                if (textSize > 12) {
                                    textSize -= 1
                                    ReadBookConfig.textSize = textSize
                                    actions.onTypographyChanged()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "A-",
                            color = colors.ink,
                            fontFamily = serifFont,
                            fontSize = 14.sp,
                        )
                    }
                    Slider(
                        value = textSize.toFloat(),
                        onValueChange = { textSize = it.roundToInt() },
                        onValueChangeFinished = {
                            ReadBookConfig.textSize = textSize
                            actions.onTypographyChanged()
                        },
                        valueRange = 12f..38f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accent,
                            activeTrackColor = colors.accent,
                            inactiveTrackColor = colors.line,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable {
                                if (textSize < 38) {
                                    textSize += 1
                                    ReadBookConfig.textSize = textSize
                                    actions.onTypographyChanged()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "A+",
                            color = colors.ink,
                            fontFamily = serifFont,
                            fontSize = 18.sp,
                        )
                    }
                    Text(
                        text = textSize.toString(),
                        color = colors.ink,
                        fontFamily = serifFont,
                        fontSize = 13.5.sp,
                    )
                }

                // 字体
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("字体", color = colors.inkSecondary, fontSize = 13.sp, modifier = Modifier.padding(end = 6.dp))
                    val wenKaiPath = BuiltinFonts.items.firstOrNull()?.value.orEmpty()
                    InkFilterChip(
                        text = "系统默认",
                        selected = selectedFont == 0,
                        onClick = {
                            selectedFont = 0
                            AppConfig.systemTypefaces = 0
                            ReadBookConfig.textFont = ""
                            actions.onTypographyChanged()
                        },
                    )
                    InkFilterChip(
                        text = "系统衬线",
                        selected = selectedFont == 1,
                        onClick = {
                            selectedFont = 1
                            AppConfig.systemTypefaces = 1
                            ReadBookConfig.textFont = ""
                            actions.onTypographyChanged()
                        },
                    )
                    if (wenKaiPath.isNotEmpty()) {
                        InkFilterChip(
                            text = "霞鹜文楷",
                            selected = selectedFont == 2,
                            onClick = {
                                selectedFont = 2
                                ReadBookConfig.textFont = wenKaiPath
                                actions.onTypographyChanged()
                            },
                        )
                    }
                }

                // 纸色背景
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("背景", color = colors.inkSecondary, fontSize = 13.sp)
                    paperBgPresets.forEach { preset ->
                        val isSelected = selectedBgHex.equals(preset.bgHex, ignoreCase = true)
                        val swatchColor = remember(preset.bgHex) { Color(preset.bgHex.toColorInt()) }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(2.dp, colors.accent, CircleShape)
                                    } else {
                                        Modifier.border(0.5.dp, colors.line, CircleShape)
                                    },
                                )
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .clickable {
                                    selectedBgHex = preset.bgHex
                                    actions.onBackgroundChanged(
                                        preset.bgHex,
                                        preset.textHex,
                                        preset.darkStatusIcon,
                                    )
                                },
                        )
                    }
                }

                // 翻页
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("翻页", color = colors.inkSecondary, fontSize = 13.sp)
                        InkSegmentedControl(
                            options = listOf("仿真", "覆盖", "滑动", "滚动"),
                            selectedIndex = selectedPageAnim,
                            onSelect = { index ->
                                selectedPageAnim = index
                                val anim = when (index) {
                                    1 -> PageAnim.coverPageAnim
                                    2 -> PageAnim.slidePageAnim
                                    3 -> PageAnim.scrollPageAnim
                                    else -> PageAnim.simulationPageAnim
                                }
                                actions.onPageAnimChanged(anim)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (state.paragraphMode) {
                        Text(
                            text = "当前为段落阅读模式，选择翻页方式将自动退出段落模式",
                            color = colors.inkSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                }

                // 排版间距
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("间距", color = colors.inkSecondary, fontSize = 13.sp)
                    InkSegmentedControl(
                        options = listOf("紧凑", "适中", "宽松"),
                        selectedIndex = spacingIndex,
                        onSelect = { index ->
                            spacingIndex = index
                            val (lineExtra, paraExtra) = when (index) {
                                0 -> 4 to 4
                                2 -> 16 to 14
                                else -> 8 to 10
                            }
                            ReadBookConfig.lineSpacingExtra = lineExtra
                            ReadBookConfig.paragraphSpacing = paraExtra
                            actions.onTypographyChanged()
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                // 屏幕亮度
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("亮度", color = colors.inkSecondary, fontSize = 13.sp)
                    Slider(
                        value = brightnessVal,
                        onValueChange = {
                            brightnessAuto = false
                            brightnessVal = it
                            actions.onBrightnessChanged(false, it)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accent,
                            activeTrackColor = colors.accent,
                            inactiveTrackColor = colors.line,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text("自动", color = colors.inkSecondary, fontSize = 12.sp)
                    InkSwitch(
                        checked = brightnessAuto,
                        onCheckedChange = { auto ->
                            brightnessAuto = auto
                            actions.onBrightnessChanged(auto, brightnessVal)
                        },
                    )
                }

                OutlinedButton(
                    onClick = {
                        actions.onCloseQuickSettings()
                        actions.onOpenMoreTypography()
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.5.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    Text("更多排版设置", fontSize = 13.5.sp)
                }
            }
        }
    }

    if (state.showMoreActions) {
        ModalBottomSheet(
            onDismissRequest = actions::onCloseMoreActions,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
            contentColor = colors.ink,
        ) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                InkListRow(
                    title = "切换书源",
                    leading = { Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = colors.inkSecondary) },
                    onClick = {
                        actions.onCloseMoreActions()
                        actions.onOpenChangeSource()
                    },
                )
                InkListRow(
                    title = "全文搜索",
                    leading = { Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.inkSecondary) },
                    onClick = {
                        actions.onCloseMoreActions()
                        actions.onOpenSearchContent()
                    },
                )
                InkListRow(
                    title = "刷新当前章节",
                    leading = { Icon(Icons.Outlined.Refresh, contentDescription = null, tint = colors.inkSecondary) },
                    onClick = {
                        actions.onCloseMoreActions()
                        actions.onRefreshChapter()
                    },
                )
                InkListRow(
                    title = "自动翻页",
                    leading = { Icon(Icons.Outlined.AutoStories, contentDescription = null, tint = colors.inkSecondary) },
                    onClick = {
                        actions.onCloseMoreActions()
                        actions.onToggleAutoPage()
                    },
                )
                InkListRow(
                    title = "书籍详情",
                    showDivider = false,
                    onClick = {
                        actions.onCloseMoreActions()
                        actions.onOpenBookDetail()
                    },
                )
            }
        }
    }

    if (keepTocAlive && currentBook != null) {
        InkReaderTocSheet(
            book = currentBook,
            currentChapterIndex = state.chapterIndex,
            onDismiss = actions::onCloseToc,
            onSelectChapter = actions::onSelectTocChapter,
            onSelectBookmark = actions::onSelectBookmark,
            onSelectHighlight = actions::onSelectHighlight,
            visible = state.showTocSheet,
        )
    }

    if (state.showChangeSourceSheet && currentBook != null) {
        InkChangeSourceSheet(
            book = currentBook,
            onDismiss = actions::onCloseChangeSource,
            onSwitchSource = actions::onSwitchSource,
        )
    }

    val breezeStatus by BreezePlaybackTracker.status.collectAsStateWithLifecycle()
    val breezeListening = breezeStatus.isRunning &&
        (breezeStatus.state == BreezePlaybackState.PLAYING ||
            breezeStatus.state == BreezePlaybackState.LOADING_PACK)
    if (!state.hasAnyVisibleLayer && breezeListening) {
        Box(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 12.dp, end = 14.dp)
                    .clip(CircleShape)
                    .clickable(onClick = actions::onOpenAloud),
                shape = CircleShape,
                color = colors.surface.copy(alpha = 0.92f),
                border = BorderStroke(0.5.dp, colors.line),
                shadowElevation = 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = when {
                            breezeStatus.state == BreezePlaybackState.LOADING_PACK ->
                                "拉取有声书…"
                            breezeStatus.isBuffering ->
                                "${breezeStatus.speaker.ifBlank { "旁白" }} · 缓冲"
                            else -> breezeStatus.speaker.ifBlank { "旁白" }
                        },
                        color = colors.ink,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (state.showReadAloudSheet) {
        InkReadAloudSheet(
            onDismiss = actions::onCloseReadAloud,
            onOpenReaderMenu = actions::onOpenReaderMenuFromAloud,
            onBackToSpeechPosition = actions::onBackToSpeechPosition,
        )
    }

    if (state.showMoreTypographySheet) {
        InkMoreTypographySheet(
            book = currentBook,
            onDismiss = actions::onCloseMoreTypography,
            onTypographyChanged = actions::onTypographyChanged,
            onParagraphModeChanged = actions::onParagraphModeChanged,
            onToggleAutoPage = actions::onToggleAutoPage,
            onOpenLegacyMore = actions::onOpenLegacyMoreConfig,
        )
    }

    state.bookmarkDraft?.let { draft ->
        InkBookmarkSheet(
            bookmark = draft,
            isExisting = state.bookmarkIsExisting,
            onDismiss = actions::onCloseBookmarkSheet,
            onSave = actions::onSaveBookmark,
            onDelete = actions::onDeleteBookmark,
        )
    }

    state.editingHighlightNote?.let { highlight ->
        InkHighlightNoteSheet(
            highlight = highlight,
            onDismiss = actions::onCloseHighlightNoteSheet,
            onSave = actions::onSaveHighlightNote,
            onDelete = actions::onHighlightDelete,
        )
    }
}

@Composable
private fun InkSelectionActionBarItem(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = InkTheme.colors
    Box(
        modifier = Modifier
            .height(48.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (accent) colors.accent else colors.ink,
            fontSize = 13.5.sp,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun DockToolButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = colors.ink,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = colors.ink,
            fontSize = 11.sp,
        )
    }
}
