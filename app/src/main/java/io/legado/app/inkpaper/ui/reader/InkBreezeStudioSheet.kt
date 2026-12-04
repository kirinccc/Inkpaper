package io.legado.app.inkpaper.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.data.entities.Book
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezeStudioClient
import io.legado.app.inkpaper.tts.BreezeStudioTaskCoordinator
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.inkpaper.tts.StudioHealthStatus
import io.legado.app.inkpaper.tts.StudioTaskStatus
import io.legado.app.inkpaper.ui.studio.InkStudioBookPushActionGrid
import io.legado.app.inkpaper.ui.studio.InkStudioChapterPickerDialog
import io.legado.app.inkpaper.ui.studio.InkStudioConnectionCard
import io.legado.app.inkpaper.ui.studio.InkStudioLocalCacheCard
import io.legado.app.inkpaper.ui.studio.InkStudioTaskBannerCard
import io.legado.app.inkpaper.ui.studio.InkStudioWifiPrefetchCard
import io.legado.app.inkpaper.ui.studio.StudioCachedBookRow
import io.legado.app.inkpaper.ui.studio.clearAllStudioCache
import io.legado.app.inkpaper.ui.studio.loadStudioCachedBooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val taskState by BreezeStudioTaskCoordinator.state.collectAsStateWithLifecycle()

    var studioUrl by remember { mutableStateOf(BreezeTtsConfig.studioBaseUrl) }
    var studioToken by remember { mutableStateOf(BreezeTtsConfig.studioToken) }
    var isTestingHealth by remember { mutableStateOf(false) }
    var healthText by remember { mutableStateOf("") }
    var isPcConnected by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }
    var cachedBooks by remember { mutableStateOf<List<StudioCachedBookRow>>(emptyList()) }
    var cacheTotalBytes by remember { mutableStateOf(0L) }
    var cacheMessage by remember { mutableStateOf("") }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showChapterPicker by remember { mutableStateOf(false) }

    val activeBook = currentBook
    val bookHash = remember(activeBook?.bookUrl) {
        activeBook?.let { BreezeContentDigest.bookHash(it.bookUrl) }.orEmpty()
    }
    var localChapterCount by remember(bookHash) { mutableStateOf(0) }
    var pcReadyCount by remember(bookHash) { mutableStateOf<Int?>(null) }
    var pcProbed by remember(bookHash) { mutableStateOf(false) }

    val legacyEngines = onOpenLegacyEngines

    LaunchedEffect(refreshTick, taskState.completedVersion) {
        val loaded = withContext(Dispatchers.IO) { loadStudioCachedBooks() }
        cachedBooks = loaded.first
        cacheTotalBytes = loaded.second
    }

    LaunchedEffect(bookHash, refreshTick, taskState.completedVersion) {
        if (bookHash.isBlank()) return@LaunchedEffect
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

            if (taskState.status != StudioTaskStatus.IDLE) {
                InkStudioTaskBannerCard(
                    taskState = taskState,
                    onCancel = { BreezeStudioTaskCoordinator.cancelCurrentTask() },
                    onDismiss = { BreezeStudioTaskCoordinator.dismissBanner() },
                )
            }

            InkStudioConnectionCard(
                studioUrl = studioUrl,
                studioToken = studioToken,
                onUrlChange = {
                    studioUrl = it
                    BreezeTtsConfig.studioBaseUrl = it
                },
                onTokenChange = {
                    studioToken = it
                    BreezeTtsConfig.studioToken = it
                },
                isTestingHealth = isTestingHealth,
                healthText = healthText,
                isConnected = isPcConnected,
                collapsible = false,
                onTestConnection = {
                    if (!isTestingHealth) {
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
                                isPcConnected = true
                                healthText = describeStudioHealth(status)
                                refreshTick++
                            }.onFailure { error ->
                                isPcConnected = false
                                healthText = error.localizedMessage?.takeIf { it.isNotBlank() }
                                    ?: "无法连接 PC Studio，请检查地址与网络"
                            }
                        }
                    }
                },
            )

            if (activeBook != null) {
                InkCardGroup {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "当前书籍同步", color = colors.ink, fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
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
                        InkStudioBookPushActionGrid(
                            currentChapterIndex = currentChapterIndex,
                            taskRunning = taskState.isRunning,
                            onPushUpcoming = { count ->
                                BreezeStudioTaskCoordinator.startPushUpcoming(
                                    book = activeBook,
                                    startChapterIndex = currentChapterIndex,
                                    count = count,
                                )
                            },
                            onOpenCustomChapterPicker = { showChapterPicker = true },
                            onSyncBook = {
                                BreezeStudioTaskCoordinator.startSyncBook(bookHash, activeBook.name)
                            },
                        )
                    }
                }
            }

            InkStudioWifiPrefetchCard()

            InkStudioLocalCacheCard(
                cachedBooks = cachedBooks,
                cacheTotalBytes = cacheTotalBytes,
                cacheMessage = cacheMessage,
                onDeleteBookCache = { row ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            BreezeChapterPackStore.instance.deleteBookPacks(row.bookHash)
                        }
                        cacheMessage = "已清理《${row.title}》的本地缓存"
                        refreshTick++
                    }
                },
                onRequestClearAll = { showClearAllConfirm = true },
            )
        }
    }

    if (showChapterPicker && activeBook != null) {
        InkStudioChapterPickerDialog(
            book = activeBook,
            initialFocusChapterIndex = currentChapterIndex,
            onDismiss = { showChapterPicker = false },
        )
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
                        withContext(Dispatchers.IO) { clearAllStudioCache() }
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

private fun describeStudioHealth(status: StudioHealthStatus): String =
    "已连接 · 协议 v${status.protocolVersion} · " +
        (if (status.engineReady) "引擎就绪" else "引擎未就绪") +
        (if (status.authRequired) " · 鉴权通过" else "") +
        (if (status.version.isNotBlank()) " · ${status.version}" else "")
