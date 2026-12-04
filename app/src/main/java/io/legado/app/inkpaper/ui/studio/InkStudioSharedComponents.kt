package io.legado.app.inkpaper.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.data.appDb
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkSwitch
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.inkpaper.tts.StudioTaskKind
import io.legado.app.inkpaper.tts.StudioTaskStatus
import io.legado.app.inkpaper.tts.StudioTaskUiState
import splitties.init.appCtx
import java.io.File
import java.util.Locale

/** One row of the local offline pack cache, joined with the shelf book title when known. */
data class StudioCachedBookRow(
    val bookHash: String,
    val title: String,
    val chapterCount: Int,
    val totalBytes: Long,
)

fun formatStudioPackSize(bytes: Long): String = if (bytes < 1024L * 1024L) {
    String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
} else {
    String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
}

fun loadStudioCachedBooks(): Pair<List<StudioCachedBookRow>, Long> {
    val store = BreezeChapterPackStore.instance
    val namesByHash = runCatching {
        appDb.bookDao.all.associate { BreezeContentDigest.bookHash(it.bookUrl) to it.name }
    }.getOrDefault(emptyMap())
    val rows = store.listAllBookStats().map { stat ->
        StudioCachedBookRow(
            bookHash = stat.bookHash,
            title = namesByHash[stat.bookHash]?.takeIf { it.isNotBlank() }
                ?: stat.bookHash.take(8),
            chapterCount = stat.chapterCount,
            totalBytes = stat.totalBytes,
        )
    }
    return rows to store.totalPackBytes()
}

fun clearAllStudioCache() {
    val store = BreezeChapterPackStore.instance
    store.listAllBookStats().forEach { store.deleteBookPacks(it.bookHash) }
    File(appCtx.filesDir, "breeze_audio_cache").deleteRecursively()
    File(appCtx.filesDir, "breeze_cast").deleteRecursively()
}

@Composable
fun InkStudioTaskBannerCard(
    taskState: StudioTaskUiState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (taskState.status == StudioTaskStatus.IDLE) return
    val colors = InkTheme.colors
    val title = when {
        taskState.status == StudioTaskStatus.RUNNING && taskState.kind == StudioTaskKind.PUSH ->
            "正在后台推送 · 《${taskState.bookTitle}》"

        taskState.status == StudioTaskStatus.RUNNING && taskState.kind == StudioTaskKind.SYNC_BOOK ->
            "正在后台同步 · 《${taskState.bookTitle}》"

        taskState.status == StudioTaskStatus.RUNNING && taskState.kind == StudioTaskKind.SYNC_ALL ->
            "正在一键同步全部书籍"

        taskState.status == StudioTaskStatus.COMPLETED -> "后台任务已完成"
        taskState.status == StudioTaskStatus.CANCELLED -> "任务已取消"
        taskState.status == StudioTaskStatus.FAILED -> "任务失败"
        else -> "后台任务"
    }
    InkCardGroup(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                color = colors.ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (taskState.isRunning) {
                if (taskState.total > 0) {
                    LinearProgressIndicator(
                        progress = {
                            (taskState.current.toFloat() / taskState.total.toFloat())
                                .coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.line,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.line,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = taskState.message,
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancel) {
                        Text("取消", color = colors.accent, fontSize = 12.sp)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = taskState.message,
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text("关闭", color = colors.accent, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun InkStudioBookPushActionGrid(
    currentChapterIndex: Int,
    taskRunning: Boolean,
    onPushUpcoming: (Int) -> Unit,
    onOpenCustomChapterPicker: () -> Unit,
    onSyncBook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    val shape = RoundedCornerShape(10.dp)
    val buttonPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { onPushUpcoming(1) },
                enabled = !taskRunning,
                shape = shape,
                border = BorderStroke(0.5.dp, colors.line),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                contentPadding = buttonPadding,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "推送当前章",
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = { onPushUpcoming(5) },
                enabled = !taskRunning,
                shape = shape,
                border = BorderStroke(0.5.dp, colors.line),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                contentPadding = buttonPadding,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "推送后 5 章",
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { onPushUpcoming(20) },
                enabled = !taskRunning,
                shape = shape,
                border = BorderStroke(0.5.dp, colors.line),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                contentPadding = buttonPadding,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "推送后 20 章",
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onOpenCustomChapterPicker,
                enabled = !taskRunning,
                shape = shape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.accent,
                    contentColor = if (colors.useTonalPrimary) colors.accent else colors.inkOnSolid,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "自定义选章…",
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        OutlinedButton(
            onClick = onSyncBook,
            enabled = !taskRunning,
            shape = shape,
            border = BorderStroke(0.5.dp, colors.line),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
            contentPadding = PaddingValues(vertical = 10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "同步本书已合成章节",
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun InkStudioConnectionCard(
    studioUrl: String,
    studioToken: String,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    isTestingHealth: Boolean,
    healthText: String,
    isConnected: Boolean,
    collapsible: Boolean = false,
    onTestConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    var expanded by remember(collapsible, isConnected) {
        mutableStateOf(!collapsible || !isConnected)
    }
    InkCardGroup(modifier = modifier) {
        if (!expanded && collapsible && isConnected) {
            InkListRow(
                title = "PC Studio 连接",
                subtitle = "$studioUrl · 已连接",
                showDivider = false,
                trailing = {
                    TextButton(onClick = { expanded = true }) {
                        Text("展开设置", color = colors.inkSecondary, fontSize = 12.sp)
                    }
                },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "PC Studio 连接",
                        color = colors.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (collapsible && isConnected) {
                        TextButton(onClick = { expanded = false }) {
                            Text("收起", color = colors.inkSecondary, fontSize = 12.sp)
                        }
                    }
                }
                OutlinedTextField(
                    value = studioUrl,
                    onValueChange = onUrlChange,
                    label = { Text("PC Studio 地址") },
                    placeholder = { Text("http://192.168.x.x:8081") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.line,
                        focusedLabelColor = colors.accent,
                        unfocusedLabelColor = colors.inkSecondary,
                        cursorColor = colors.accent,
                        focusedTextColor = colors.ink,
                        unfocusedTextColor = colors.ink,
                        focusedContainerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.surface,
                        unfocusedContainerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = studioToken,
                    onValueChange = onTokenChange,
                    label = { Text("访问令牌（可选）") },
                    placeholder = { Text("X-Studio-Token") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.line,
                        focusedLabelColor = colors.accent,
                        unfocusedLabelColor = colors.inkSecondary,
                        cursorColor = colors.accent,
                        focusedTextColor = colors.ink,
                        unfocusedTextColor = colors.ink,
                        focusedContainerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.surface,
                        unfocusedContainerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = onTestConnection,
                    enabled = !isTestingHealth,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.useTonalPrimary) colors.accentSoft else colors.accent,
                        contentColor = if (colors.useTonalPrimary) colors.accent else colors.inkOnSolid,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (isTestingHealth) "测试中…" else "测试连接")
                }
                if (healthText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.chip,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = healthText,
                            color = colors.inkSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InkStudioWifiPrefetchCard(modifier: Modifier = Modifier) {
    var wifiAutoPrefetch by remember { mutableStateOf(BreezeTtsConfig.wifiAutoPrefetch) }
    InkCardGroup(modifier = modifier) {
        InkListRow(
            title = "Wi-Fi 下自动预拉后续已合成章节",
            subtitle = "阅读或听书时在 Wi-Fi 下静默缓存后续章节包",
            showDivider = false,
            trailing = {
                InkSwitch(
                    checked = wifiAutoPrefetch,
                    onCheckedChange = {
                        wifiAutoPrefetch = it
                        BreezeTtsConfig.wifiAutoPrefetch = it
                    },
                )
            },
        )
    }
}

@Composable
fun InkStudioLocalCacheCard(
    cachedBooks: List<StudioCachedBookRow>,
    cacheTotalBytes: Long,
    cacheMessage: String,
    onDeleteBookCache: (StudioCachedBookRow) -> Unit,
    onRequestClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InkTheme.colors
    InkCardGroup(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "本地离线包缓存",
                        color = colors.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "共 ${cachedBooks.size} 本 · " +
                            "${cachedBooks.sumOf { it.chapterCount }} 章 · " +
                            formatStudioPackSize(cacheTotalBytes),
                        color = colors.inkSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                if (cachedBooks.isNotEmpty()) {
                    TextButton(onClick = onRequestClearAll) {
                        Text("清空全部", color = colors.accent, fontSize = 12.sp)
                    }
                }
            }
            if (cachedBooks.isEmpty()) {
                InkEmptyState(
                    title = "暂无本地离线有声书缓存",
                    subtitle = "在 PC Studio 合成并同步章节后，这里会显示离线有声书的占用空间。",
                )
            } else {
                cachedBooks.forEachIndexed { index, row ->
                    InkListRow(
                        title = row.title,
                        subtitle = "${row.chapterCount} 章 · ${formatStudioPackSize(row.totalBytes)}",
                        showDivider = index < cachedBooks.lastIndex,
                        trailing = {
                            TextButton(onClick = { onDeleteBookCache(row) }) {
                                Text("清理", color = colors.accent, fontSize = 12.sp)
                            }
                        },
                    )
                }
            }
            if (cacheMessage.isNotBlank()) {
                Text(
                    text = cacheMessage,
                    color = colors.inkSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
