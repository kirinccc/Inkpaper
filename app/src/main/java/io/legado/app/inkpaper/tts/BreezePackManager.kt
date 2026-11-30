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
        val bookSource = appDb.bookSourceDao.getBookSource(book.origin)
        val bookHash = BreezeContentDigest.bookHash(book.bookUrl)
        val cast = BreezeCastStore.instance.getBookCast(book.bookUrl)
        val defaultVoices = mapOf(
            "narrator" to BreezeTtsConfig.narratorVoiceId,
            "male" to BreezeTtsConfig.maleVoiceId,
            "female" to BreezeTtsConfig.femaleVoiceId,
            "elder" to BreezeTtsConfig.elderVoiceId,
        )
        val store = BreezeChapterPackStore.instance
        var submitted = 0
        var skipped = 0
        var failed = 0
        for ((position, chapter) in targets.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                val rawContent = readChapterContent(
                    book = book,
                    chapter = chapter,
                    bookSource = bookSource,
                    nextChapterUrl = allChapters.firstOrNull { it.index == chapter.index + 1 }?.url,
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
                    // Only the first submitted chapter carries the full cast; later ones pass
                    // just user-locked entries so a stale unlocked snapshot cannot overwrite
                    // cast state already advanced on the Studio side.
                    val chapterCast = if (submitted == 0) cast else cast.filter { it.lockedByUser }
                    BreezeStudioClient.submitChapters(
                        bookUrl = book.bookUrl,
                        bookHash = bookHash,
                        bookTitle = book.name,
                        cast = chapterCast,
                        chapters = listOf(
                            StudioChapterSubmitPayload(
                                chapterIndex = chapter.index,
                                chapterUrl = chapter.url,
                                title = chapter.title,
                                paragraphs = paragraphs,
                                contentDigest = digestResult.contentDigest,
                                includesTitle = digestResult.includesTitle,
                                dramaMode = BreezeTtsConfig.dramaMode.id,
                                stylePreset = BreezeTtsConfig.stylePreset.id,
                            ),
                        ),
                        defaultVoices = defaultVoices,
                    ).getOrThrow()
                    submitted++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed++
            }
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

    suspend fun syncReadyPacksForBook(
        bookUrl: String,
        store: BreezeChapterPackStore = BreezeChapterPackStore.instance,
    ): Result<SyncPacksResult> = withContext(Dispatchers.IO) {
        try {
            val bookHash = BreezeContentDigest.bookHash(bookUrl)
            val statuses = BreezeStudioClient.getBookChaptersStatus(bookHash).getOrThrow()
            val targets = selectChaptersForSync(statuses) { digest ->
                store.getLocalPackVersion(bookHash, digest)
            }
            var downloaded = 0
            var upToDate = 0
            var failed = 0
            for (target in targets) {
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
            }
            runCatching {
                BreezeStudioClient.getBookCast(bookHash).getOrNull()?.let { remote ->
                    BreezeCastStore.instance.mergeRemoteCast(bookUrl, remote.cast)
                }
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

    fun launchWifiSilentPrefetch(
        scope: CoroutineScope,
        context: Context,
        book: Book?,
        chapterIndex: Int,
    ) {
        if (book == null || book.bookUrl.isBlank()) return
        if (!BreezeTtsConfig.isLocalStudioMode()) return
        if (!BreezeTtsConfig.preferChapterPack) return
        if (BreezeTtsConfig.studioBaseUrl.isBlank()) return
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
