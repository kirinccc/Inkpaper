package io.legado.app.inkpaper.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkSwitch
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezePackManager
import io.legado.app.inkpaper.tts.BreezeStudioClient
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.Locale

private data class CachedBookRow(
    val bookHash: String,
    val title: String,
    val chapterCount: Int,
    val totalBytes: Long,
)

private typealias StudioTask = suspend (onProgress: (String) -> Unit) -> String

private val pushPresets = listOf(1 to "推送当前章", 5 to "推送后 5 章", 20 to "推送后 20 章")

private val outlineShape = RoundedCornerShape(10.dp)

private fun formatPackSize(bytes: Long): String = if (bytes < 1024L * 1024L) {
    String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
} else {
    String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
}

/** Delete every downloaded chapter pack, leaving the shared silence cache untouched. */
private fun BreezeChapterPackStore.clearAll() {
    listAllBookStats().forEach { deleteBookPacks(it.bookHash) }
}

private suspend fun pushChapters(
    book: Book,
    startChapterIndex: Int,
    count: Int,
    onProgress: (String) -> Unit,
): String {
    val result = BreezePackManager.pushUpcomingChapters(
        book = book,
        startChapterIndex = startChapterIndex,
        count = count,
        onProgress = { p -> onProgress("正在推送 ${p.current}/${p.total} · ${p.currentTitle}") },
    )
    val failed = if (result.failedCount > 0) "，失败 ${result.failedCount} 章" else ""
    return "已提交 ${result.submittedCount} 章，跳过 ${result.skippedCount} 章$failed"
}

private suspend fun syncPacks(bookUrl: String, onProgress: (String) -> Unit): String {
    onProgress("正在同步已合成章节…")
    val result = BreezePackManager.syncReadyPacksForBook(bookUrl = bookUrl).getOrThrow()
    val extra = buildString {
        if (result.upToDateCount > 0) append("，已是最新 ${result.upToDateCount} 章")
        if (result.failedCount > 0) append("，失败 ${result.failedCount} 章")
    }
    return "同步完成：下载 ${result.downloadedCount} 章$extra"
}

private fun loadCachedBooks(): Pair<List<CachedBookRow>, Long> {
    val store = BreezeChapterPackStore.instance
    val names = runCatching {
        appDb.bookDao.all.associate { BreezeContentDigest.bookHash(it.bookUrl) to it.name }
    }.getOrDefault(emptyMap())
    val rows = store.listAllBookStats().map { stat ->
        CachedBookRow(
            bookHash = stat.bookHash,
            title = names[stat.bookHash]?.takeIf { it.isNotBlank() } ?: stat.bookHash.take(8),
            chapterCount = stat.chapterCount,
            totalBytes = stat.totalBytes,
        )
    }
    return rows to store.totalPackBytes()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkBreezeConfigSheet(
    onDismiss: () -> Unit,
    currentBook: Book? = null,
    currentChapterIndex: Int = 0,
    onOpenLegacyEngines: (() -> Unit)? = null,
) {
    val colors = InkTheme.colors
    val scope = rememberCoroutineScope()

    var studioUrl by remember { mutableStateOf(BreezeTtsConfig.studioBaseUrl) }
    var studioToken by remember { mutableStateOf(BreezeTtsConfig.studioToken) }
    var isTestingHealth by remember { mutableStateOf(false) }
    var healthText by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var cachedBooks by remember { mutableStateOf<List<CachedBookRow>>(emptyList()) }
    var cacheTotalBytes by remember { mutableStateOf(0L) }
    var cacheMessage by remember { mutableStateOf("") }
    var showClearAllConfirm by remember { mutableStateOf(false) }

    val book = currentBook
    val legacyEngines = onOpenLegacyEngines

    fun launchStudioTask(task: StudioTask) {
        if (busy) return
        BreezeTtsConfig.studioBaseUrl = studioUrl
        BreezeTtsConfig.studioToken = studioToken
        if (!BreezeTtsConfig.hasStudioUrl()) {
            progressText = "请先填写 PC Studio 局域网地址"
            return
        }
        busy = true
        progressText = "正在连接 PC Studio…"
        scope.launch {
            try {
                progressText = task { message -> progressText = message }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                progressText = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "操作失败"
            } finally {
                busy = false
                refreshTick++
            }
        }
    }

    LaunchedEffect(refreshTick) {
        val loaded = withContext(Dispatchers.IO) { loadCachedBooks() }
        cachedBooks = loaded.first
        cacheTotalBytes = loaded.second
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bg, contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "PC 有声书工作台", color = colors.ink, fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                if (legacyEngines != null) {
                    TextButton(onClick = legacyEngines) {
                        Text("切换引擎", color = colors.inkSecondary, fontSize = 12.5.sp)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, "关闭", tint = colors.inkSecondary, modifier = Modifier.size(20.dp))
                }
            }

            InkCardGroup {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("PC Studio 连接", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    OutlinedTextField(
                        value = studioUrl,
                        onValueChange = { studioUrl = it; BreezeTtsConfig.studioBaseUrl = it },
                        label = { Text("PC Studio 地址") },
                        placeholder = { Text("http://192.168.x.x:8081") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = studioToken,
                        onValueChange = { studioToken = it; BreezeTtsConfig.studioToken = it },
                        label = { Text("访问令牌（可选）") },
                        placeholder = { Text("X-Studio-Token") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (isTestingHealth) return@Button
                            BreezeTtsConfig.studioBaseUrl = studioUrl
                            BreezeTtsConfig.studioToken = studioToken
                            isTestingHealth = true
                            healthText = "正在连接…"
                            scope.launch {
                                val result = BreezeStudioClient.checkHealth(
                                    studioBaseUrl = studioUrl, token = studioToken,
                                )
                                isTestingHealth = false
                                result.onSuccess { status ->
                                    healthText = "已连接 · 协议 v${status.protocolVersion} · " +
                                        (if (status.engineReady) "引擎就绪" else "引擎未就绪") +
                                        (if (status.authRequired) " · 鉴权通过" else "") +
                                        (if (status.version.isNotBlank()) " · ${status.version}" else "")
                                    refreshTick++
                                }.onFailure { error ->
                                    healthText = error.localizedMessage?.takeIf { it.isNotBlank() }
                                        ?: "无法连接 PC Studio，请检查地址与网络"
                                }
                            }
                        },
                        enabled = !isTestingHealth, shape = outlineShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.ink, contentColor = colors.inkOnSolid,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (isTestingHealth) "测试中…" else "测试连接") }
                    if (healthText.isNotBlank()) {
                        Text(
                            text = healthText, color = colors.inkSecondary, fontSize = 11.5.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (book != null) {
                val activeBook = book
                val bookHash = remember(activeBook.bookUrl) { BreezeContentDigest.bookHash(activeBook.bookUrl) }
                var localChapterCount by remember(bookHash) { mutableStateOf(0) }
                var pcReadyCount by remember(bookHash) { mutableStateOf<Int?>(null) }
                var pcProbed by remember(bookHash) { mutableStateOf(false) }

                LaunchedEffect(bookHash, refreshTick) {
                    localChapterCount = withContext(Dispatchers.IO) {
                        BreezeChapterPackStore.instance.bookStats(bookHash).chapterCount
                    }
                    pcProbed = false
                    pcReadyCount = null
                    if (BreezeTtsConfig.hasStudioUrl()) {
                        val statuses = BreezeStudioClient.getBookChaptersStatus(bookHash, fastProbe = true).getOrNull()
                        pcProbed = true
                        pcReadyCount = statuses?.count { it.status == "ready" }
                    }
                }

                InkCardGroup {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("当前书籍同步", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = activeBook.name, color = colors.ink, fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val pcText = if (!pcProbed) "" else if (pcReadyCount != null) {
                                " · PC 已合成 $pcReadyCount 章"
                            } else {
                                " · PC 未连接"
                            }
                            Text(
                                text = "本地已缓存 $localChapterCount 章$pcText",
                                color = colors.inkSecondary, fontSize = 11.5.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pushPresets.forEach { (count, label) ->
                                OutlinedButton(
                                    onClick = { launchStudioTask { pushChapters(activeBook, currentChapterIndex, count, it) } },
                                    enabled = !busy, shape = outlineShape,
                                    border = BorderStroke(0.5.dp, colors.line),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                    contentPadding = PaddingValues(4.dp, 8.dp),
                                    modifier = Modifier.weight(1f),
                                ) { Text(label, fontSize = 12.sp, maxLines = 1) }
                            }
                        }
                        OutlinedButton(
                            onClick = { launchStudioTask { syncPacks(activeBook.bookUrl, it) } },
                            enabled = !busy, shape = outlineShape,
                            border = BorderStroke(0.5.dp, colors.line),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("同步全部已合成章节", fontSize = 13.sp) }
                        if (progressText.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (busy) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = colors.ink)
                                }
                                Text(
                                    text = progressText, color = colors.inkSecondary,
                                    fontSize = 11.5.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            InkCardGroup {
                var wifiAutoPrefetch by remember { mutableStateOf(BreezeTtsConfig.wifiAutoPrefetch) }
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

            InkCardGroup {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "本地离线包缓存", color = colors.ink,
                                fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "共 ${cachedBooks.size} 本 · " +
                                    "${cachedBooks.sumOf { it.chapterCount }} 章 · " +
                                    formatPackSize(cacheTotalBytes),
                                color = colors.inkSecondary, fontSize = 11.5.sp,
                            )
                        }
                        if (cachedBooks.isNotEmpty()) {
                            TextButton(onClick = { showClearAllConfirm = true }) {
                                Text("清空全部", color = colors.inkSecondary, fontSize = 12.sp)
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
                                subtitle = "${row.chapterCount} 章 · ${formatPackSize(row.totalBytes)}",
                                showDivider = index < cachedBooks.lastIndex,
                                trailing = {
                                    TextButton(onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                BreezeChapterPackStore.instance.deleteBookPacks(row.bookHash)
                                            }
                                            cacheMessage = "已清理《${row.title}》的本地缓存"
                                            refreshTick++
                                        }
                                    }) { Text("清理", color = colors.ink, fontSize = 12.sp) }
                                },
                            )
                        }
                    }
                    if (cacheMessage.isNotBlank()) {
                        Text(
                            text = cacheMessage, color = colors.inkSecondary,
                            fontSize = 11.5.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("清空全部离线缓存") },
            text = { Text("将删除全部已下载的章节包与旧版本缓存文件，此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearAllConfirm = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            BreezeChapterPackStore.instance.clearAll()
                            runCatching { File(appCtx.filesDir, "breeze_audio_cache").deleteRecursively() }
                            runCatching { File(appCtx.filesDir, "breeze_cast").deleteRecursively() }
                        }
                        cacheMessage = "已清空全部本地离线有声书缓存"
                        refreshTick++
                    }
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) { Text("取消") }
            },
        )
    }
}
