package io.legado.app.inkpaper.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkFilterChip
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkSwitch
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeLiveStatus
import io.legado.app.inkpaper.tts.BreezePackManager
import io.legado.app.inkpaper.tts.BreezePlaybackState
import io.legado.app.inkpaper.tts.BreezePlaybackTracker
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val breezeNoticeStates = setOf(
    BreezePlaybackState.PC_UNCONFIGURED,
    BreezePlaybackState.PC_OFFLINE,
    BreezePlaybackState.CHAPTER_NOT_SUBMITTED,
    BreezePlaybackState.CHAPTER_SYNTHESIZING,
    BreezePlaybackState.ERROR,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkReadAloudSheet(
    onDismiss: () -> Unit,
    onOpenEngineDialog: () -> Unit,
    onOpenReaderMenu: (() -> Unit)? = null,
    onBackToSpeechPosition: (() -> Unit)? = null,
) {
    val colors = InkTheme.colors
    val serifFont = InkTheme.serifFont
    val context = LocalContext.current

    val breezeStatus by BreezePlaybackTracker.status.collectAsStateWithLifecycle()
    val configVersion by BreezeTtsConfig.configVersion.collectAsStateWithLifecycle()

    var isPlaying by remember { mutableStateOf(BaseReadAloudService.isPlay()) }
    var followSys by remember { mutableStateOf(AppConfig.ttsFlowSys) }
    var speechRate by remember { mutableIntStateOf(AppConfig.ttsSpeechRate.coerceIn(1, 25)) }
    var breezeSpeed by remember(configVersion) { mutableFloatStateOf(BreezeTtsConfig.speedMultiplier) }
    var timerMinutes by remember { mutableIntStateOf(BaseReadAloudService.timeMinute) }
    var chapterStop by remember { mutableIntStateOf(BaseReadAloudService.chapterToStop) }
    var followingPosition by remember { mutableStateOf(ReadAloud.followReadAloudPosition) }
    var chapterTitle by remember { mutableStateOf(ReadBook.curTextChapter?.title.orEmpty()) }

    val isBreezeEngine = remember(configVersion) {
        ReadAloud.ttsEngine == BreezeTtsConfig.ENGINE_ID
    }
    val engineName = remember(configVersion) { ReadAloud.getEngineName(context) }
    val currentBook = ReadBook.book

    var showBreezeStudio by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            isPlaying = BaseReadAloudService.isPlay()
            timerMinutes = BaseReadAloudService.timeMinute
            chapterStop = BaseReadAloudService.chapterToStop
            followingPosition = ReadAloud.followReadAloudPosition
            chapterTitle = ReadBook.curTextChapter?.title.orEmpty()
            delay(400L)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isBreezeEngine) "离线有声书" else "听书",
                        color = colors.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (chapterTitle.isNotBlank()) {
                        Text(
                            text = chapterTitle,
                            color = colors.inkSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isBreezeEngine && breezeStatus.speaker.isNotBlank()) {
                        val nowPlaying = buildString {
                            append(breezeStatus.speaker)
                            if (breezeStatus.voiceName.isNotBlank()) {
                                append(" · ").append(breezeStatus.voiceName)
                            }
                            if (breezeStatus.emotion.isNotBlank()) {
                                append("（").append(breezeStatus.emotion).append("）")
                            }
                            if (breezeStatus.isBuffering) append(" · 缓冲中")
                        }
                        Text(
                            text = nowPlaying,
                            color = colors.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onOpenReaderMenu != null) {
                        Text(
                            text = "阅读菜单",
                            color = colors.ink,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    onDismiss()
                                    onOpenReaderMenu()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    Text(
                        text = "退出",
                        color = colors.inkSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                ReadAloud.stop(context)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            if (isBreezeEngine) {
                BreezeStatusNotice(
                    status = breezeStatus,
                    book = currentBook,
                    chapterIndex = ReadBook.durChapterIndex,
                    onOpenStudio = { showBreezeStudio = true },
                    onRetry = { ReadBook.readAloud() },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { ReadAloud.prevChapter(context) }) {
                    Icon(
                        imageVector = Icons.Outlined.FastRewind,
                        contentDescription = "上一章",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(
                    onClick = {
                        ReadAloud.prevParagraph(context)
                        isPlaying = true
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SkipPrevious,
                        contentDescription = "上一段",
                        tint = colors.ink,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.ink)
                        .clickable {
                            if (!BaseReadAloudService.isRun) {
                                ReadBook.readAloud()
                                isPlaying = true
                            } else if (isPlaying) {
                                ReadAloud.pause(context)
                                isPlaying = false
                            } else {
                                ReadAloud.resume(context)
                                isPlaying = true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = colors.inkOnSolid,
                        modifier = Modifier.size(28.dp),
                    )
                }

                IconButton(
                    onClick = {
                        ReadAloud.nextParagraph(context)
                        isPlaying = true
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SkipNext,
                        contentDescription = "下一段",
                        tint = colors.ink,
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(onClick = { ReadAloud.nextChapter(context) }) {
                    Icon(
                        imageVector = Icons.Outlined.FastForward,
                        contentDescription = "下一章",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            if (!followingPosition) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onBackToSpeechPosition != null) {
                        InkFilterChip(
                            text = "回到朗读位置",
                            selected = true,
                            onClick = {
                                onDismiss()
                                onBackToSpeechPosition()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    InkFilterChip(
                        text = "从当前页朗读",
                        selected = false,
                        onClick = {
                            ReadBook.readAloud()
                            isPlaying = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (isBreezeEngine) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("本地无损倍速", color = colors.inkSecondary, fontSize = 13.sp)
                        Text(
                            text = String.format(Locale.getDefault(), "%.2fx", breezeSpeed),
                            color = colors.ink,
                            fontFamily = serifFont,
                            fontSize = 12.5.sp,
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { speed ->
                            val label = if (speed == 1.0f) "1.0x" else "${speed}x"
                            InkFilterChip(
                                text = label,
                                selected = kotlin.math.abs(breezeSpeed - speed) < 0.03f,
                                onClick = {
                                    breezeSpeed = speed
                                    BreezeTtsConfig.speedMultiplier = speed
                                    ReadAloud.upTtsSpeechRate(context)
                                },
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("语速", color = colors.inkSecondary, fontSize = 13.sp)
                    Slider(
                        value = speechRate.toFloat(),
                        enabled = !followSys,
                        onValueChange = { speechRate = it.roundToInt() },
                        onValueChangeFinished = {
                            AppConfig.ttsSpeechRate = speechRate
                            ReadAloud.upTtsSpeechRate(context)
                        },
                        valueRange = 1f..25f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.ink,
                            activeTrackColor = colors.ink,
                            inactiveTrackColor = colors.line,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (followSys) "系统" else "$speechRate",
                        color = colors.ink,
                        fontFamily = serifFont,
                        fontSize = 12.5.sp,
                    )
                    InkSwitch(
                        checked = followSys,
                        onCheckedChange = { enabled ->
                            followSys = enabled
                            AppConfig.ttsFlowSys = enabled
                            ReadAloud.upTtsSpeechRate(context)
                        },
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val timerHeader = when {
                    chapterStop > 0 -> "定时停止 · 剩余 $chapterStop 章"
                    timerMinutes > 0 -> "定时停止 · 剩余 $timerMinutes 分"
                    else -> "定时停止"
                }
                Text(timerHeader, color = colors.inkSecondary, fontSize = 13.sp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0 to "关闭", 15 to "15 分", 30 to "30 分", 60 to "60 分").forEach { (mins, label) ->
                        InkFilterChip(
                            text = label,
                            selected = chapterStop == 0 && timerMinutes == mins,
                            onClick = {
                                chapterStop = 0
                                timerMinutes = mins
                                ReadAloud.setTimer(context, mins)
                            },
                        )
                    }
                    listOf(1 to "读完本章", 2 to "2 章后", 5 to "5 章后").forEach { (count, label) ->
                        InkFilterChip(
                            text = label,
                            selected = chapterStop == count,
                            onClick = {
                                timerMinutes = 0
                                chapterStop = count
                                ReadAloud.setChapterStop(context, count)
                            },
                        )
                    }
                }
            }

            InkCardGroup {
                val breezeSubtitle = if (BreezeTtsConfig.hasStudioUrl()) {
                    "已配置 PC 局域网同步"
                } else {
                    "未配置 PC Studio 地址"
                }
                InkListRow(
                    title = "PC 有声书工作台",
                    subtitle = breezeSubtitle,
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    onClick = { showBreezeStudio = true },
                )

                InkListRow(
                    title = "切换朗读引擎",
                    subtitle = engineName.ifBlank { "系统默认引擎" },
                    leading = {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                        )
                    },
                    showDivider = false,
                    onClick = {
                        onDismiss()
                        onOpenEngineDialog()
                    },
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }

    if (showBreezeStudio) {
        InkBreezeConfigSheet(
            onDismiss = { showBreezeStudio = false },
            currentBook = ReadBook.book,
            currentChapterIndex = ReadBook.durChapterIndex,
            onOpenLegacyEngines = {
                onDismiss()
                onOpenEngineDialog()
            },
        )
    }
}

@Composable
private fun BreezeStatusNotice(
    status: BreezeLiveStatus,
    book: Book?,
    chapterIndex: Int,
    onOpenStudio: () -> Unit,
    onRetry: () -> Unit,
) {
    if (status.state !in breezeNoticeStates) return

    val colors = InkTheme.colors
    val scope = rememberCoroutineScope()
    var pushing by remember { mutableStateOf(false) }
    var feedback by remember(status.state) { mutableStateOf("") }

    val fallbackMessage = when (status.state) {
        BreezePlaybackState.PC_UNCONFIGURED -> "未配置 PC Studio 地址，且本地没有本章有声书"
        BreezePlaybackState.PC_OFFLINE -> "未连接到 PC Studio，请确认电脑端已开启并在同一局域网"
        BreezePlaybackState.CHAPTER_NOT_SUBMITTED -> "本章尚未在 PC 端合成，可先将本章推送到 PC"
        BreezePlaybackState.CHAPTER_SYNTHESIZING -> "PC 端正在合成本章，完成后可拉取播放"
        else -> "离线有声书状态异常，请稍后重试"
    }
    val message = status.message?.takeIf { it.isNotBlank() } ?: fallbackMessage

    fun push(count: Int) {
        val target = book ?: return
        if (pushing) return
        pushing = true
        feedback = "正在推送 $count 章…"
        scope.launch {
            val result = runCatching {
                BreezePackManager.pushUpcomingChapters(
                    book = target,
                    startChapterIndex = chapterIndex,
                    count = count,
                    onProgress = { progress ->
                        feedback = buildString {
                            append("推送中 ${progress.current}/${progress.total}")
                            if (progress.currentTitle.isNotBlank()) {
                                append(" · ").append(progress.currentTitle)
                            }
                        }
                    },
                )
            }
            pushing = false
            result.onSuccess { pushed ->
                feedback = buildString {
                    append("已推送 ").append(pushed.submittedCount).append(" 章")
                    if (pushed.skippedCount > 0) append("，跳过 ").append(pushed.skippedCount).append(" 章")
                    if (pushed.failedCount > 0) append("，失败 ").append(pushed.failedCount).append(" 章")
                    append(" · 可刷新状态")
                }
            }.onFailure { error ->
                feedback = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "推送失败，请检查 PC 连接后重试"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(0.5.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            color = colors.ink,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )

        if (status.state == BreezePlaybackState.CHAPTER_SYNTHESIZING) {
            val progressText = if (status.totalSegments > 0) {
                "${status.completedSegments}/${status.totalSegments} 句 · " +
                    "${(status.synthProgress * 100).toInt().coerceIn(0, 100)}%"
            } else {
                status.synthStage.takeIf { it.isNotBlank() } ?: "合成中"
            }
            Text(
                text = progressText,
                color = colors.inkSecondary,
                fontSize = 11.5.sp,
                fontFamily = InkTheme.serifFont,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (status.state) {
                BreezePlaybackState.PC_UNCONFIGURED -> {
                    PaperActionButton("配置 PC 地址", emphasized = true, onClick = onOpenStudio)
                    PaperActionButton("重试连接", onClick = onRetry)
                }
                BreezePlaybackState.PC_OFFLINE -> {
                    PaperActionButton("配置 PC 地址", onClick = onOpenStudio)
                    PaperActionButton("重试连接", emphasized = true, onClick = onRetry)
                }
                BreezePlaybackState.CHAPTER_NOT_SUBMITTED -> {
                    PaperActionButton(
                        text = if (pushing) "推送中…" else "推送本章合成",
                        enabled = !pushing && book != null,
                        emphasized = true,
                        onClick = { push(1) },
                    )
                    PaperActionButton(
                        text = "推送后 5 章",
                        enabled = !pushing && book != null,
                        onClick = { push(5) },
                    )
                    PaperActionButton(
                        text = "刷新状态",
                        enabled = !pushing,
                        onClick = onRetry,
                    )
                }
                BreezePlaybackState.CHAPTER_SYNTHESIZING -> {
                    PaperActionButton("刷新状态", emphasized = true, onClick = onRetry)
                }
                BreezePlaybackState.ERROR -> {
                    PaperActionButton("重试", emphasized = true, onClick = onRetry)
                    PaperActionButton("工作台设置", onClick = onOpenStudio)
                }
                else -> Unit
            }
        }

        if (feedback.isNotBlank()) {
            Text(
                text = feedback,
                color = colors.inkSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PaperActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
) {
    val colors = InkTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (emphasized) colors.ink else colors.chip)
            .alpha(if (enabled) 1f else 0.45f)
            .border(0.5.dp, colors.line, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (emphasized) colors.inkOnSolid else colors.ink,
            fontSize = 12.sp,
            fontWeight = if (emphasized) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
