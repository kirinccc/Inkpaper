package io.legado.app.inkpaper.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.book.isNotShelf
import io.legado.app.inkpaper.design.InkBookCover
import io.legado.app.inkpaper.design.InkCardGroup
import io.legado.app.inkpaper.design.InkEmptyState
import io.legado.app.inkpaper.design.InkListRow
import io.legado.app.inkpaper.design.InkPageHeader
import io.legado.app.inkpaper.design.InkTheme
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezeStudioClient
import io.legado.app.inkpaper.tts.BreezeStudioTaskCoordinator
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.inkpaper.tts.StudioBookSummary
import io.legado.app.inkpaper.tts.StudioHealthStatus
import io.legado.app.inkpaper.tts.StudioTaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun InkAudioStudioScreen(modifier: Modifier = Modifier) {
    val colors = InkTheme.colors
    val scope = rememberCoroutineScope()

    val taskState by BreezeStudioTaskCoordinator.state.collectAsStateWithLifecycle()
    val configVersion by BreezeTtsConfig.configVersion.collectAsStateWithLifecycle()

    val shelfBooks by remember {
        appDb.bookDao.flowAll().map { list ->
            list.filterNot { it.isNotShelf }.sortedWith(
                compareBy<Book> { it.order >= 0 }.thenByDescending { it.durChapterTime },
            )
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val shelfTitleByHash = remember(shelfBooks) {
        shelfBooks.associate { BreezeContentDigest.bookHash(it.bookUrl) to it.name }
    }

    var selectedBookUrl by remember { mutableStateOf(BreezeTtsConfig.lastSelectedBookUrl) }
    val selectedBook = remember(shelfBooks, selectedBookUrl) {
        shelfBooks.firstOrNull { it.bookUrl == selectedBookUrl } ?: shelfBooks.firstOrNull()
    }

    var refreshTick by remember { mutableStateOf(0) }
    var studioUrl by remember { mutableStateOf(BreezeTtsConfig.studioBaseUrl) }
    var studioToken by remember { mutableStateOf(BreezeTtsConfig.studioToken) }
    var isTestingHealth by remember { mutableStateOf(false) }
    var healthText by remember { mutableStateOf("") }
    var isPcConnected by remember { mutableStateOf(false) }
    var pcBooks by remember { mutableStateOf<List<StudioBookSummary>>(emptyList()) }
    var pcBooksError by remember { mutableStateOf<String?>(null) }
    var pcBooksLoading by remember { mutableStateOf(false) }
    var localChapterCount by remember { mutableStateOf(0) }
    var pcReadyCount by remember { mutableStateOf<Int?>(null) }
    var pcProbed by remember { mutableStateOf(false) }
    var cachedBooks by remember { mutableStateOf<List<StudioCachedBookRow>>(emptyList()) }
    var cacheTotalBytes by remember { mutableStateOf(0L) }
    var cacheMessage by remember { mutableStateOf("") }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showBookPicker by remember { mutableStateOf(false) }
    var showChapterPicker by remember { mutableStateOf(false) }

    LaunchedEffect(refreshTick, configVersion, taskState.completedVersion) {
        val loaded = withContext(Dispatchers.IO) { loadStudioCachedBooks() }
        cachedBooks = loaded.first
        cacheTotalBytes = loaded.second

        if (BreezeTtsConfig.hasStudioUrl()) {
            val previousHealthText = healthText
            val wasConnected = isPcConnected
            if (!isTestingHealth) {
                val health = BreezeStudioClient.checkHealth()
                health.onSuccess { status ->
                    isPcConnected = true
                    if (previousHealthText.isBlank() || wasConnected ||
                        previousHealthText.contains("失败") || previousHealthText.startsWith("无法")
                    ) {
                        healthText = describeStudioHealth(status)
                    }
                }.onFailure { error ->
                    isPcConnected = false
                    if (previousHealthText.isBlank() || wasConnected ||
                        previousHealthText.contains("失败") || previousHealthText.startsWith("无法")
                    ) {
                        healthText = error.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "无法连接 PC Studio，请检查地址与网络"
                    }
                }
            }
            pcBooksLoading = true
            val booksResult = BreezeStudioClient.listBooks(fastProbe = true)
            pcBooksLoading = false
            booksResult.onSuccess { books ->
                pcBooks = books
                pcBooksError = null
            }.onFailure { error ->
                pcBooksError = error.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "无法获取电脑端合成清单"
            }
        } else {
            isPcConnected = false
            pcBooks = emptyList()
            pcBooksError = null
            pcBooksLoading = false
        }
    }

    LaunchedEffect(selectedBook?.bookUrl, refreshTick, configVersion, taskState.completedVersion) {
        val book = selectedBook
        if (book == null) {
            localChapterCount = 0
            pcProbed = false
            pcReadyCount = null
            return@LaunchedEffect
        }
        val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        InkPageHeader(title = "有声书") {
            IconButton(onClick = { refreshTick++ }) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (taskState.status != StudioTaskStatus.IDLE) {
                item {
                    InkStudioTaskBannerCard(
                        taskState = taskState,
                        onCancel = { BreezeStudioTaskCoordinator.cancelCurrentTask() },
                        onDismiss = { BreezeStudioTaskCoordinator.dismissBanner() },
                    )
                }
            }

            item {
                InkCardGroup {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "书籍合成推送",
                            color = colors.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        val activeBook = selectedBook
                        if (activeBook == null) {
                            InkEmptyState(
                                title = "书架暂无书籍",
                                subtitle = "先将书籍加入书架，即可在这里推送章节到 PC 合成",
                            )
                        } else {
                            val bookHash = remember(activeBook.bookUrl) {
                                BreezeContentDigest.bookHash(activeBook.bookUrl)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showBookPicker = true },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                InkBookCover(
                                    coverUrl = activeBook.getDisplayCover(),
                                    title = activeBook.name,
                                    author = activeBook.author,
                                    modifier = Modifier.size(width = 44.dp, height = 60.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = activeBook.name,
                                        color = colors.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "当前进度：第 ${activeBook.durChapterIndex + 1} 章" +
                                            (activeBook.durChapterTitle?.takeIf { it.isNotBlank() }
                                                ?.let { " · $it" }.orEmpty()),
                                        color = colors.inkSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val pcText = if (!pcProbed) {
                                        ""
                                    } else if (pcReadyCount != null) {
                                        " · PC 已合成 $pcReadyCount 章"
                                    } else {
                                        " · PC 未连接"
                                    }
                                    Text(
                                        text = "本地已缓存 $localChapterCount 章$pcText",
                                        color = colors.inkSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(onClick = { showBookPicker = true }) {
                                    Text("切换书籍", color = colors.ink, fontSize = 12.sp)
                                }
                            }
                            InkStudioBookPushActionGrid(
                                currentChapterIndex = activeBook.durChapterIndex,
                                taskRunning = taskState.isRunning,
                                onPushUpcoming = { count ->
                                    BreezeStudioTaskCoordinator.startPushUpcoming(
                                        book = activeBook,
                                        startChapterIndex = activeBook.durChapterIndex,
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
            }

            item {
                InkCardGroup {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "电脑端合成清单",
                                    color = colors.ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (BreezeTtsConfig.hasStudioUrl() && !pcBooksLoading && pcBooks.isNotEmpty()) {
                                    Text(
                                        text = "共 ${pcBooks.size} 本 · " +
                                            "可同步 ${pcBooks.sumOf { it.ready }} 章",
                                        color = colors.inkSecondary,
                                        fontSize = 11.5.sp,
                                    )
                                }
                            }
                            TextButton(
                                onClick = { BreezeStudioTaskCoordinator.startSyncAllReadyBooks(pcBooks) },
                                enabled = pcBooks.any { it.ready > 0 } && !taskState.isRunning,
                            ) {
                                Text("一键同步全部", color = colors.ink, fontSize = 12.sp)
                            }
                        }
                        when {
                            !BreezeTtsConfig.hasStudioUrl() -> {
                                Text(
                                    text = "请先在下方配置 PC Studio 地址",
                                    color = colors.inkSecondary,
                                    fontSize = 12.sp,
                                )
                            }

                            pcBooksLoading && pcBooks.isEmpty() -> {
                                Text(
                                    text = "正在获取电脑端合成清单…",
                                    color = colors.inkSecondary,
                                    fontSize = 12.sp,
                                )
                            }

                            pcBooksError != null && pcBooks.isEmpty() -> {
                                Text(
                                    text = pcBooksError.orEmpty(),
                                    color = colors.inkSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = { refreshTick++ }) {
                                    Text("重试", color = colors.ink, fontSize = 12.sp)
                                }
                            }

                            pcBooks.isEmpty() -> {
                                InkEmptyState(
                                    title = "电脑端暂无合成任务",
                                    subtitle = "选择上方书籍推送章节后，这里会实时展示合成进度。",
                                )
                            }

                            else -> {
                                pcBooks.forEachIndexed { index, book ->
                                    val displayTitle = book.bookTitle.ifBlank {
                                        shelfTitleByHash[book.bookHash] ?: book.bookHash.take(8)
                                    }
                                    val subtitle = buildString {
                                        append("已合成 ${book.ready}/${book.total} 章")
                                        if (book.pending > 0) append(" · 合成中 ${book.pending}")
                                        if (book.failed > 0) append(" · 失败 ${book.failed}")
                                        if (book.diskBytes > 0) {
                                            append(" · ${formatStudioPackSize(book.diskBytes)}")
                                        }
                                    }
                                    InkListRow(
                                        title = displayTitle,
                                        subtitle = subtitle,
                                        showDivider = index < pcBooks.lastIndex,
                                        trailing = {
                                            if (book.ready > 0) {
                                                TextButton(
                                                    enabled = !taskState.isRunning,
                                                    onClick = {
                                                        BreezeStudioTaskCoordinator.startSyncBook(
                                                            bookHash = book.bookHash,
                                                            bookTitle = displayTitle,
                                                        )
                                                    },
                                                ) {
                                                    Text("同步", color = colors.ink, fontSize = 12.sp)
                                                }
                                            } else if (book.pending > 0) {
                                                Text(
                                                    text = "合成中",
                                                    color = colors.inkSecondary,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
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
                    collapsible = true,
                    onTestConnection = {
                        if (!isTestingHealth) {
                            BreezeTtsConfig.studioBaseUrl = studioUrl
                            BreezeTtsConfig.studioToken = studioToken
                            isTestingHealth = true
                            healthText = "正在连接…"
                            scope.launch {
                                val result = BreezeStudioClient.checkHealth(
                                    studioBaseUrl = studioUrl,
                                    token = studioToken,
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
            }

            item {
                InkStudioWifiPrefetchCard()
            }

            item {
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
    }

    if (showBookPicker) {
        InkStudioBookPickerDialog(
            books = shelfBooks,
            selectedBookUrl = selectedBook?.bookUrl.orEmpty(),
            onSelect = { book ->
                selectedBookUrl = book.bookUrl
                BreezeTtsConfig.lastSelectedBookUrl = book.bookUrl
            },
            onDismiss = { showBookPicker = false },
        )
    }

    if (showChapterPicker && selectedBook != null) {
        InkStudioChapterPickerDialog(
            book = selectedBook,
            initialFocusChapterIndex = selectedBook.durChapterIndex,
            onDismiss = { showChapterPicker = false },
        )
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("清空全部离线缓存") },
            text = { Text("将删除全部已下载的章节包与旧版本缓存文件，此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllConfirm = false
                        scope.launch {
                            withContext(Dispatchers.IO) { clearAllStudioCache() }
                            cacheMessage = "已清空全部本地离线有声书缓存"
                            refreshTick++
                        }
                    },
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun describeStudioHealth(status: StudioHealthStatus): String =
    "已连接 · 协议 v${status.protocolVersion} · " +
        (if (status.engineReady) "引擎就绪" else "引擎未就绪") +
        (if (status.authRequired) " · 鉴权通过" else "") +
        (if (status.version.isNotBlank()) " · ${status.version}" else "")
