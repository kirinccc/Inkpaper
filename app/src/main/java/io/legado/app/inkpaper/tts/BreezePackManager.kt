package io.legado.app.inkpaper.tts

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class BatchPushProgress(
    val current: Int,
    val total: Int,
    val submitted: Int,
    val skipped: Int,
    val failed: Int,
    val currentTitle: String = "",
)

data class BatchPushResult(
    val submittedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
)

data class SyncPacksResult(
    val downloadedCount: Int,
    val upToDateCount: Int,
    val failedCount: Int,
)

data class SyncAllBooksResult(
    val syncedBooks: Int,
    val downloadedChapters: Int,
    val upToDateChapters: Int,
    val failedBooks: Int,
    val failedChapters: Int,
)

private fun StudioChapterStatus.isDownloadable(localVersionLookup: (String) -> Long): Boolean {
    if (status != "ready") return false
    if (contentDigest.isBlank()) return false
    return packVersion > localVersionLookup(contentDigest)
}

/** Chapters that Studio has finished and that are newer than the locally stored pack. */
internal fun selectChaptersForSync(
    remoteStatuses: List<StudioChapterStatus>,
    localVersionLookup: (String) -> Long,
): List<StudioChapterStatus> {
    return remoteStatuses
        .filter { it.isDownloadable(localVersionLookup) }
        .sortedBy { it.chapterIndex }
}

/** Look-ahead window worth silently prefetching while the user reads on Wi-Fi. */
internal fun selectWifiPrefetchTargets(
    remoteStatuses: List<StudioChapterStatus>,
    currentChapterIndex: Int,
    lookaheadCount: Int = 5,
    localVersionLookup: (String) -> Long,
): List<StudioChapterStatus> {
    if (lookaheadCount <= 0) return emptyList()
    val from = currentChapterIndex + 1
    val to = currentChapterIndex + lookaheadCount
    return remoteStatuses
        .filter { it.chapterIndex in from..to && it.isDownloadable(localVersionLookup) }
        .sortedBy { it.chapterIndex }
}

object BreezePackManager {

    private const val WIFI_PREFETCH_THROTTLE_MS = 60_000L
    private const val WIFI_PREFETCH_LOOKAHEAD = 5
    private const val PREFETCH_THROTTLE_CLEANUP_SIZE = 256

    /** `bookHash:chapterIndex` -> epoch millis of the last silent prefetch launch. */
    private val wifiPrefetchThrottle = ConcurrentHashMap<String, Long>()

    fun isWifiConnected(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    suspend fun pushUpcomingChapters(
        book: Book,
        startChapterIndex: Int,
        count: Int,
        rateLimitMs: Long = 650L,
        onProgress: (BatchPushProgress) -> Unit = {},
    ): BatchPushResult = withContext(Dispatchers.IO) {
        val allChapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val targets = allChapters
            .asSequence()
            .filter { !it.isVolume && it.index >= startChapterIndex }
            .take(count.coerceAtLeast(0))
            .toList()
        pushSelectedChapters(
            book = book,
            chapters = targets,
            skipRemoteHandled = false,
            remoteStatuses = null,
            rateLimitMs = rateLimitMs,
            onProgress = onProgress,
        )
    }

    suspend fun pushSelectedChapters(
        book: Book,
        chapters: List<BookChapter>,
        skipRemoteHandled: Boolean = false,
        remoteStatuses: List<StudioChapterStatus>? = null,
        rateLimitMs: Long = 650L,
        onProgress: (BatchPushProgress) -> Unit = {},
    ): BatchPushResult = withContext(Dispatchers.IO) {
        val targets = chapters
            .filter { !it.isVolume }
            .distinctBy { it.index }
            .sortedBy { it.index }
        if (targets.isEmpty()) {
            return@withContext BatchPushResult(0, 0, 0)
        }
        val allChapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val nextUrlByIndex = allChapters.associate { it.index to it.url }
        val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
        val store = BreezeChapterPackStore.instance
        val remoteHandledIndices = if (skipRemoteHandled) {
            val statuses = remoteStatuses
                ?: BreezeStudioClient.getBookChaptersStatus(bookHash, fastProbe = true)
                    .getOrNull()
                    .orEmpty()
            statuses.asSequence()
                .filter { isRemoteStatusReady(it.status) || isRemoteStatusSynthesizing(it.status) }
                .map { it.chapterIndex }
                .toSet()
        } else {
            emptySet()
        }
        var submitted = 0
        var skipped = 0
        var failed = 0
        for ((position, chapter) in targets.withIndex()) {
            try {
                if (chapter.index in remoteHandledIndices) {
                    skipped++
                } else {
                    val rawContent = readChapterContent(
                        book = book,
                        chapter = chapter,
                        bookSource = bookSource,
                        nextChapterUrl = nextUrlByIndex[chapter.index + 1],
                        rateLimitMs = rateLimitMs,
                    ) ?: throw IOException("章节内容为空: ${chapter.title}")
                    val paragraphs = ContentProcessor.get(book)
                        .getContent(book, chapter, rawContent, includeTitle = true)
                        .toString()
                        .split("\n")
                        .filter { it.isNotEmpty() }
                    if (paragraphs.isEmpty()) throw IOException("章节没有可朗读内容: ${chapter.title}")
                    val digestResult = BreezeContentDigest.computeContentDigest(paragraphs, chapter.title)
                    if (store.hasValidPack(bookHash, digestResult.contentDigest)) {
                        skipped++
                    } else {
                        BreezeStudioClient.submitChapters(
                            bookUrl = book.bookUrl,
                            bookHash = bookHash,
                            bookTitle = book.name,
                            chapters = listOf(
                                StudioChapterSubmitPayload(
                                    chapterIndex = chapter.index,
                                    chapterUrl = chapter.url,
                                    title = chapter.title,
                                    paragraphs = paragraphs,
                                    contentDigest = digestResult.contentDigest,
                                    includesTitle = digestResult.includesTitle,
                                ),
                            ),
                        ).getOrThrow()
                        submitted++
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed++
            }
            currentCoroutineContext().ensureActive()
            onProgress(
                BatchPushProgress(
                    current = position + 1,
                    total = targets.size,
                    submitted = submitted,
                    skipped = skipped,
                    failed = failed,
                    currentTitle = chapter.title,
                ),
            )
        }
        BatchPushResult(submittedCount = submitted, skippedCount = skipped, failedCount = failed)
    }

    suspend fun ensureBookChaptersLoaded(book: Book): Result<List<BookChapter>> =
        withContext(Dispatchers.IO) {
            val cached = appDb.bookChapterDao.getChapterList(book.bookUrl)
            if (cached.isNotEmpty()) {
                return@withContext Result.success(cached)
            }
            try {
                if (book.isLocal) {
                    val toc = LocalBook.getChapterList(book)
                    if (toc.isEmpty()) {
                        return@withContext Result.failure(IOException("本地书籍目录为空"))
                    }
                    appDb.runInTransaction {
                        appDb.bookChapterDao.delByBook(book.bookUrl)
                        appDb.bookChapterDao.insert(*toc.toTypedArray())
                        appDb.bookDao.update(
                            book.copy(
                                totalChapterNum = toc.size,
                                latestChapterTitle = toc.lastOrNull()?.title ?: book.latestChapterTitle,
                            ),
                        )
                    }
                    Result.success(toc)
                } else {
                    val source = appDb.bookSourceDao.getBookSource(book.origin)
                        ?: return@withContext Result.failure(
                            IOException("未找到对应书源，无法加载目录"),
                        )
                    var workingBook = book.copy()
                    if (workingBook.tocUrl.isBlank()) {
                        workingBook = WebBook.getBookInfoAwait(source, workingBook)
                    }
                    if (workingBook.tocUrl.isBlank()) {
                        return@withContext Result.failure(
                            IOException("书籍目录地址为空，无法加载目录"),
                        )
                    }
                    val toc = WebBook.getChapterListAwait(source, workingBook).getOrThrow()
                    if (toc.isEmpty()) {
                        return@withContext Result.failure(IOException("未获取到有效目录"))
                    }
                    workingBook.totalChapterNum = toc.size
                    workingBook.latestChapterTitle =
                        toc.lastOrNull()?.title ?: workingBook.latestChapterTitle
                    appDb.runInTransaction {
                        appDb.bookChapterDao.delByBook(workingBook.bookUrl)
                        appDb.bookChapterDao.insert(*toc.toTypedArray())
                        appDb.bookDao.update(workingBook)
                    }
                    Result.success(toc)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }

    suspend fun syncReadyPacksForBook(
        bookUrl: String,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
    ): Result<SyncPacksResult> =
        syncReadyPacksByHash(BreezeContentDigest.bookHash(bookUrl), store)

    suspend fun syncReadyPacksByHash(
        bookHash: String,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<SyncPacksResult> = withContext(Dispatchers.IO) {
        try {
            val statuses = BreezeStudioClient.getBookChaptersStatus(bookHash).getOrThrow()
            val targets = selectChaptersForSync(statuses) { digest ->
                store.getLocalPackVersion(bookHash, digest)
            }
            var downloaded = 0
            var upToDate = 0
            var failed = 0
            for ((index, target) in targets.withIndex()) {
                currentCoroutineContext().ensureActive()
                val knownVersion = store.getLocalPackVersion(bookHash, target.contentDigest)
                val result = BreezeStudioClient.downloadChapterPack(
                    bookHash = bookHash,
                    contentDigest = target.contentDigest,
                    knownPackVersion = knownVersion,
                    store = store,
                )
                if (result.isSuccess) {
                    if (result.getOrNull() != null) downloaded++ else upToDate++
                } else {
                    failed++
                }
                onProgress(index + 1, targets.size)
            }
            currentCoroutineContext().ensureActive()
            Result.success(
                SyncPacksResult(
                    downloadedCount = downloaded,
                    upToDateCount = upToDate,
                    failedCount = failed,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun syncAllReadyBooks(
        books: List<StudioBookSummary>,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
        onProgress: (bookIndex: Int, totalBooks: Int, bookTitle: String) -> Unit = { _, _, _ -> },
    ): SyncAllBooksResult = withContext(Dispatchers.IO) {
        val readyBooks = books.filter { it.ready > 0 && it.bookHash.isNotBlank() }
        var syncedBooks = 0
        var downloadedChapters = 0
        var upToDateChapters = 0
        var failedBooks = 0
        var failedChapters = 0
        for ((index, book) in readyBooks.withIndex()) {
            currentCoroutineContext().ensureActive()
            val displayTitle = book.bookTitle.ifBlank { book.bookHash }
            onProgress(index + 1, readyBooks.size, displayTitle)
            val summary = syncReadyPacksByHash(book.bookHash, store).getOrNull()
            if (summary == null) {
                failedBooks++
                continue
            }
            downloadedChapters += summary.downloadedCount
            upToDateChapters += summary.upToDateCount
            failedChapters += summary.failedCount
            if (summary.failedCount == 0 ||
                summary.downloadedCount + summary.upToDateCount > 0
            ) {
                syncedBooks++
            } else {
                failedBooks++
            }
        }
        SyncAllBooksResult(
            syncedBooks = syncedBooks,
            downloadedChapters = downloadedChapters,
            upToDateChapters = upToDateChapters,
            failedBooks = failedBooks,
            failedChapters = failedChapters,
        )
    }

    fun launchWifiSilentPrefetch(
        scope: CoroutineScope,
        context: Context,
        book: Book?,
        chapterIndex: Int,
    ) {
        if (book == null || book.bookUrl.isBlank()) return
        if (!BreezeTtsConfig.wifiAutoPrefetch) return
        if (!BreezeTtsConfig.hasStudioUrl()) return
        if (!isWifiConnected(context)) return

        val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
        val throttleKey = "$bookHash:$chapterIndex"
        val now = System.currentTimeMillis()
        val lastLaunch = wifiPrefetchThrottle[throttleKey]
        if (lastLaunch != null && now - lastLaunch < WIFI_PREFETCH_THROTTLE_MS) return
        wifiPrefetchThrottle[throttleKey] = now
        if (wifiPrefetchThrottle.size > PREFETCH_THROTTLE_CLEANUP_SIZE) {
            val cutoff = now - WIFI_PREFETCH_THROTTLE_MS
            for (key in wifiPrefetchThrottle.keys) {
                val timestamp = wifiPrefetchThrottle[key]
                if (timestamp != null && timestamp < cutoff) wifiPrefetchThrottle.remove(key, timestamp)
            }
        }

        scope.launch(Dispatchers.IO) {
            try {
                val statuses = BreezeStudioClient
                    .getBookChaptersStatus(bookHash, fastProbe = true)
                    .getOrNull() ?: return@launch
                val store = BreezeChapterPackStore.instance
                val targets = selectWifiPrefetchTargets(
                    remoteStatuses = statuses,
                    currentChapterIndex = chapterIndex,
                    lookaheadCount = WIFI_PREFETCH_LOOKAHEAD,
                ) { digest -> store.getLocalPackVersion(bookHash, digest) }
                for (target in targets) {
                    currentCoroutineContext().ensureActive()
                    try {
                        BreezeStudioClient.downloadChapterPack(
                            bookHash = bookHash,
                            contentDigest = target.contentDigest,
                            knownPackVersion = store.getLocalPackVersion(
                                bookHash,
                                target.contentDigest,
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Silent best-effort prefetch: never disturb reading.
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Silent best-effort prefetch: never disturb reading.
            }
        }
    }

    private suspend fun readChapterContent(
        book: Book,
        chapter: BookChapter,
        bookSource: BookSource?,
        nextChapterUrl: String?,
        rateLimitMs: Long,
    ): String? {
        BookHelp.getContent(book, chapter)?.let { return it }
        if (book.isLocal) return LocalBook.getContent(book, chapter)
        if (bookSource == null) return null
        val fetched = WebBook.getContentAwait(
            bookSource = bookSource,
            book = book,
            bookChapter = chapter,
            nextChapterUrl = nextChapterUrl,
            needSave = true,
        )
        // Rate-limit the next source fetch so a batch push cannot get the source blocked.
        delay(rateLimitMs.coerceAtLeast(500L))
        return fetched
    }
}
