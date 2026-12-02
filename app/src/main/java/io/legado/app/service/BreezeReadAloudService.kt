package io.legado.app.service

import android.app.PendingIntent
import android.net.Uri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.constant.AppLog
import io.legado.app.inkpaper.tts.BreezeChapterPackStore
import io.legado.app.inkpaper.tts.BreezeContentDigest
import io.legado.app.inkpaper.tts.BreezeLiveStatus
import io.legado.app.inkpaper.tts.BreezePackManager
import io.legado.app.inkpaper.tts.BreezePlaybackState
import io.legado.app.inkpaper.tts.BreezePlaybackTracker
import io.legado.app.inkpaper.tts.BreezeStudioClient
import io.legado.app.inkpaper.tts.BreezeTtsConfig
import io.legado.app.inkpaper.tts.ChapterAudioPack
import io.legado.app.inkpaper.tts.StudioChapterStatus
import io.legado.app.inkpaper.tts.StudioHttpException
import io.legado.app.model.ReadBook
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val MAX_BREEZE_QUEUE_ITEMS = 6
private const val BREEZE_MEDIA_PREFIX = "breeze:"
private const val BREEZE_PAUSE_PREFIX = "breeze-pause:"

private const val PAGE_MODE_LOCATE_FAILED_MESSAGE =
    "当前处于按页朗读模式，离线有声书暂无法定位段落，请关闭“按页朗读”后重试"

/** Dispatch the remote Studio chapter state to the deterministic offline playback state machine. */
internal fun classifyRemoteChapterStatus(status: StudioChapterStatus?): BreezePlaybackState {
    if (status == null) return BreezePlaybackState.CHAPTER_NOT_SUBMITTED
    return when (status.status.trim().lowercase()) {
        "ready" -> BreezePlaybackState.LOADING_PACK
        "pending", "directing", "synthesizing", "queued", "running" ->
            BreezePlaybackState.CHAPTER_SYNTHESIZING
        "failed" -> BreezePlaybackState.ERROR
        else -> BreezePlaybackState.ERROR
    }
}

class BreezeReadAloudService : BaseReadAloudService(), Player.Listener {

    private val exoPlayer: ExoPlayer by lazy {
        ExoPlayer.Builder(this).build()
    }

    private val playbackSessionId = AtomicLong()
    private val completedParagraphUpTo = AtomicInteger(-1)
    private var producerJob: Job? = null
    private var playIndexJob: Job? = null
    private var playErrorCount = 0

    private val segmentMetaMap = ConcurrentHashMap<String, SegmentPlaybackMeta>()

    private data class SegmentPlaybackMeta(
        val sessionId: Long,
        val paragraphIndex: Int,
        val isLastInParagraph: Boolean,
        val charOffsetInParagraph: Int,
        val charLength: Int,
        val speaker: String,
        val emotion: String,
        val voiceName: String,
        val bookHash: String = "",
        val contentDigest: String = "",
    )

    override fun onCreate() {
        super.onCreate()
        exoPlayer.addListener(this)
        applyLocalPlaybackSpeed()
    }

    override fun onDestroy() {
        invalidatePlaybackSession()
        cancelJobs()
        BreezePlaybackTracker.reset()
        super.onDestroy()
        exoPlayer.release()
    }

    override fun play() {
        if (paragraphMode && paragraphWaitingForChapter) return
        pageChanged = false
        playStop()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("Breeze 朗读列表为空")
            ReadBook.readAloud()
            return
        }

        super.play()
        applyLocalPlaybackSpeed()
        val sessionId = playbackSessionId.incrementAndGet()
        completedParagraphUpTo.set(nowSpeak - 1)
        playErrorCount = 0
        BreezePlaybackTracker.update {
            it.copy(
                state = BreezePlaybackState.LOADING_PACK,
                isRunning = true,
                isBuffering = true,
                speaker = "准备中",
                message = null,
            )
        }
        startBreezeProducer(sessionId)
    }

    override fun playStop() {
        invalidatePlaybackSession()
        cancelJobs()
        segmentMetaMap.clear()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        playIndexJob?.cancel()
    }

    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        runCatching {
            playIndexJob?.cancel()
            exoPlayer.pause()
        }
        // Keep reminder cards (ERROR / PC_OFFLINE / ...) intact; only a real playback
        // pause should flip the running flags.
        BreezePlaybackTracker.update { status ->
            if (status.state == BreezePlaybackState.PLAYING ||
                status.state == BreezePlaybackState.LOADING_PACK
            ) {
                status.copy(isRunning = false, isBuffering = false)
            } else {
                status
            }
        }
    }

    override fun resumeReadAloud() {
        super.resumeReadAloud()
        runCatching {
            if (pageChanged || exoPlayer.mediaItemCount == 0) {
                play()
            } else {
                applyLocalPlaybackSpeed()
                exoPlayer.play()
                updateCurrentPlaybackTracking()
            }
        }
    }

    override fun upSpeechRate(reset: Boolean) {
        applyLocalPlaybackSpeed()
    }

    private fun applyLocalPlaybackSpeed() {
        val speed = BreezeTtsConfig.speedMultiplier
        exoPlayer.playbackParameters = PlaybackParameters(speed)
    }

    /**
     * Deterministic offline-pack state machine:
     * local pack -> PC Studio status -> download / synthesizing / error reminder.
     */
    private fun startBreezeProducer(sessionId: Long) {
        val paragraphsSnapshot = contentList.toList()
        val firstIndex = nowSpeak.coerceAtLeast(0)
        val initialTrimOffset = if (!paragraphMode && paragraphStartPos > 0) paragraphStartPos else 0
        val resolved = runCatching { resolveCurrentChapterDigest() }.getOrNull()
        val chapterTitle = textChapter?.chapter?.title.orEmpty()

        producerJob = lifecycleScope.launch(IO) {
            try {
                if (resolved == null) {
                    haltWithState(sessionId) {
                        it.copy(
                            state = BreezePlaybackState.ERROR,
                            isRunning = false,
                            isBuffering = false,
                            message = "当前章节暂无可朗读正文",
                        )
                    }
                    return@launch
                }
                val (bookHash, contentDigest, logicalParagraphs) = resolved

                // 1. Local pack always wins: play immediately, no network in the path.
                val localPack = BreezeChapterPackStore.instance.loadPack(bookHash, contentDigest)
                if (localPack != null) {
                    val played = enqueueChapterPackFastPath(
                        sessionId = sessionId,
                        pack = localPack,
                        paragraphsSnapshot = paragraphsSnapshot,
                        logicalParagraphs = logicalParagraphs,
                        firstIndex = firstIndex,
                        initialTrimOffset = initialTrimOffset,
                        onPlaybackStarted = {
                            launchSilentPackMaintenance(
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                knownPackVersion = localPack.manifest.packVersion,
                            )
                        },
                    )
                    if (!played) {
                        haltWithState(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.ERROR,
                                isRunning = false,
                                isBuffering = false,
                                message = PAGE_MODE_LOCATE_FAILED_MESSAGE,
                            )
                        }
                    }
                    return@launch
                }

                // 2. No local pack: without a configured Studio URL there is nothing to play.
                if (!BreezeTtsConfig.hasStudioUrl()) {
                    haltWithState(sessionId) {
                        it.copy(
                            state = BreezePlaybackState.PC_UNCONFIGURED,
                            isRunning = false,
                            isBuffering = false,
                            bookHash = bookHash,
                            contentDigest = contentDigest,
                            chapterTitle = chapterTitle,
                            message = "本地暂无该章有声书，请先配置 PC Studio 局域网地址",
                        )
                    }
                    return@launch
                }

                // 3. Probe PC Studio and dispatch on the remote chapter status.
                val loading = updateStatusIfActive(sessionId) {
                    it.copy(
                        state = BreezePlaybackState.LOADING_PACK,
                        isRunning = true,
                        isBuffering = true,
                        bookHash = bookHash,
                        contentDigest = contentDigest,
                        chapterTitle = chapterTitle,
                        message = "正在连接 PC Studio…",
                    )
                }
                if (!loading) return@launch

                val statusesResult = BreezeStudioClient.getBookChaptersStatus(
                    bookHash = bookHash,
                    fastProbe = true,
                )
                if (statusesResult.isFailure) {
                    val unauthorized = statusesResult.exceptionOrNull()
                        ?.isStudioHttpUnauthorized() == true
                    haltWithState(sessionId) {
                        it.copy(
                            state = if (unauthorized) {
                                BreezePlaybackState.ERROR
                            } else {
                                BreezePlaybackState.PC_OFFLINE
                            },
                            isRunning = false,
                            isBuffering = false,
                            bookHash = bookHash,
                            contentDigest = contentDigest,
                            chapterTitle = chapterTitle,
                            message = if (unauthorized) {
                                "PC Studio 访问令牌（Token）校验失败，请检查工作台配置"
                            } else {
                                "本地未缓存该章，且未连接到 PC Studio（请确认电脑端已开启并在同一局域网）"
                            },
                        )
                    }
                    return@launch
                }

                val statuses = statusesResult.getOrDefault(emptyList())
                val matched = statuses.firstOrNull { it.contentDigest == contentDigest }
                when (classifyRemoteChapterStatus(matched)) {
                    BreezePlaybackState.LOADING_PACK -> {
                        val downloading = updateStatusIfActive(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.LOADING_PACK,
                                isRunning = true,
                                isBuffering = true,
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                chapterTitle = chapterTitle,
                                message = "正在从 PC 拉取本章有声书…",
                            )
                        }
                        if (!downloading) return@launch

                        val downloadResult = BreezeStudioClient.downloadChapterPack(
                            bookHash = bookHash,
                            contentDigest = contentDigest,
                        )
                        val pack = downloadResult.getOrNull()
                        if (pack == null) {
                            val reason = downloadResult.exceptionOrNull()?.localizedMessage
                            haltWithState(sessionId) {
                                it.copy(
                                    state = BreezePlaybackState.ERROR,
                                    isRunning = false,
                                    isBuffering = false,
                                    bookHash = bookHash,
                                    contentDigest = contentDigest,
                                    chapterTitle = chapterTitle,
                                    message = reason?.takeIf { it.isNotBlank() }
                                        ?.let { "下载离线章节包失败：$it" }
                                        ?: "PC Studio 未返回可用的离线章节包",
                                )
                            }
                            return@launch
                        }
                        if (!isSessionActive(sessionId)) return@launch

                        val played = enqueueChapterPackFastPath(
                            sessionId = sessionId,
                            pack = pack,
                            paragraphsSnapshot = paragraphsSnapshot,
                            logicalParagraphs = logicalParagraphs,
                            firstIndex = firstIndex,
                            initialTrimOffset = initialTrimOffset,
                            onPlaybackStarted = { launchWifiPrefetch() },
                        )
                        if (!played) {
                            haltWithState(sessionId) {
                                it.copy(
                                    state = BreezePlaybackState.ERROR,
                                    isRunning = false,
                                    isBuffering = false,
                                    message = PAGE_MODE_LOCATE_FAILED_MESSAGE,
                                )
                            }
                        }
                    }

                    BreezePlaybackState.CHAPTER_SYNTHESIZING -> {
                        val remote = matched!!
                        val stage = remote.status.trim().lowercase()
                        val message = when (stage) {
                            "directing" -> "PC 端正在分析本章剧本与角色…"
                            "pending", "queued" -> "本章已在 PC 端排队等待合成"
                            "synthesizing", "running" ->
                                "PC 端正在合成中（${remote.completedSegments}/${remote.totalSegments} 句），完成后可拉取播放"
                            else -> "PC 端正在合成中（${remote.completedSegments}/${remote.totalSegments} 句），完成后可拉取播放"
                        }
                        haltWithState(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.CHAPTER_SYNTHESIZING,
                                isRunning = false,
                                isBuffering = false,
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                chapterTitle = chapterTitle,
                                synthStage = remote.status,
                                synthProgress = remote.progress,
                                completedSegments = remote.completedSegments,
                                totalSegments = remote.totalSegments,
                                message = message,
                            )
                        }
                    }

                    BreezePlaybackState.ERROR -> {
                        haltWithState(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.ERROR,
                                isRunning = false,
                                isBuffering = false,
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                chapterTitle = chapterTitle,
                                message = "PC 端合成该章失败，请在电脑端查看日志并重试",
                            )
                        }
                    }

                    BreezePlaybackState.CHAPTER_NOT_SUBMITTED -> {
                        haltWithState(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.CHAPTER_NOT_SUBMITTED,
                                isRunning = false,
                                isBuffering = false,
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                chapterTitle = chapterTitle,
                                message = "本章尚未在 PC 端合成",
                            )
                        }
                    }

                    else -> {
                        haltWithState(sessionId) {
                            it.copy(
                                state = BreezePlaybackState.ERROR,
                                isRunning = false,
                                isBuffering = false,
                                bookHash = bookHash,
                                contentDigest = contentDigest,
                                chapterTitle = chapterTitle,
                                message = "离线有声书状态异常，请稍后重试",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("Breeze 离线播放状态机出错: ${e.localizedMessage}", e, true)
                haltWithState(sessionId) {
                    it.copy(
                        state = BreezePlaybackState.ERROR,
                        isRunning = false,
                        isBuffering = false,
                        message = e.localizedMessage ?: "离线有声书播放失败",
                    )
                }
            }
        }
    }

    private suspend fun updateStatusIfActive(
        sessionId: Long,
        update: (BreezeLiveStatus) -> BreezeLiveStatus,
    ): Boolean = withContext(Main) {
        if (!isSessionActive(sessionId)) return@withContext false
        BreezePlaybackTracker.update(update)
        true
    }

    /**
     * Publish an un-playable reminder state, then pause the service without clearing that
     * reminder (see [pauseReadAloud]).
     */
    private suspend fun haltWithState(
        sessionId: Long,
        update: (BreezeLiveStatus) -> BreezeLiveStatus,
    ) {
        withContext(Main) {
            if (!isSessionActive(sessionId)) return@withContext
            BreezePlaybackTracker.update(update)
            pauseReadAloud(true)
        }
    }

    private fun Throwable.isStudioHttpUnauthorized(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is StudioHttpException && current.code == 401) return true
            current = current.cause
        }
        return false
    }

    /**
     * Fire-and-forget pack maintenance after local playback started: fetch a newer revision
     * silently and, on Wi-Fi, prefetch the upcoming ready chapters. Never blocks playback.
     */
    private fun launchSilentPackMaintenance(
        bookHash: String,
        contentDigest: String,
        knownPackVersion: Long,
    ) {
        if (!BreezeTtsConfig.hasStudioUrl() || !BreezePackManager.isWifiConnected(this)) return
        lifecycleScope.launch(IO) {
            runCatching {
                val statuses = BreezeStudioClient
                    .getBookChaptersStatus(bookHash, fastProbe = true)
                    .getOrNull()
                val remote = statuses?.firstOrNull { it.contentDigest == contentDigest }
                if (remote != null &&
                    remote.status.trim().lowercase() == "ready" &&
                    remote.packVersion > knownPackVersion
                ) {
                    BreezeStudioClient.downloadChapterPack(
                        bookHash = bookHash,
                        contentDigest = contentDigest,
                        knownPackVersion = knownPackVersion,
                    )
                }
            }
            if (BreezeTtsConfig.wifiAutoPrefetch) {
                runCatching { launchWifiPrefetch() }
            }
        }
    }

    private fun launchWifiPrefetch() {
        if (!BreezeTtsConfig.wifiAutoPrefetch || !BreezePackManager.isWifiConnected(this)) return
        BreezePackManager.launchWifiSilentPrefetch(
            scope = lifecycleScope,
            context = this,
            book = ReadBook.book,
            chapterIndex = ReadBook.durChapterIndex,
        )
    }

    /**
     * Resolve `(bookHash, contentDigest, logicalParagraphs)` for the chapter currently being
     * read, so the downloaded offline pack can be matched byte-for-byte with the PC Studio.
     */
    private fun resolveCurrentChapterDigest(): Triple<String, String, List<String>>? {
        val bookUrl = ReadBook.book?.bookUrl?.takeIf { it.isNotBlank() } ?: return null
        val chapter = textChapter ?: return null
        // Always use the full-chapter logical paragraphs (the Studio submission source), even
        // in paragraph/page mode, so the digest never depends on the visible page slice.
        val logicalParagraphs = chapter.getNeedReadAloud(0, false, 0)
            .split("\n")
            .filter { it.isNotEmpty() }
            .ifEmpty { contentList.toList() }
        if (logicalParagraphs.isEmpty()) return null
        val bookHash = BreezeContentDigest.bookHash(bookUrl)
        val contentDigest = BreezeContentDigest.computeContentDigest(
            paragraphs = logicalParagraphs,
            chapterTitle = chapter.title.orEmpty(),
        ).contentDigest
        return Triple(bookHash, contentDigest, logicalParagraphs)
    }

    /**
     * Play a downloaded chapter pack directly from local Opus files.
     *
     * @return `true` when at least one media item was enqueued.
     */
    private suspend fun enqueueChapterPackFastPath(
        sessionId: Long,
        pack: ChapterAudioPack,
        paragraphsSnapshot: List<String>,
        logicalParagraphs: List<String>,
        firstIndex: Int,
        initialTrimOffset: Int,
        onPlaybackStarted: () -> Unit = {},
    ): Boolean {
        val segments = pack.manifest.segments
        if (segments.isEmpty()) return false
        val logicalToRuntime = BreezeContentDigest.mapLogicalToRuntimeParagraphIndices(
            logicalParagraphs = logicalParagraphs,
            runtimeParagraphs = paragraphsSnapshot,
        )
        // Page mode cannot fall back to live synthesis any more: if the current page cannot
        // be located in the full-chapter mapping, fail so the state machine shows a reminder.
        if (readAloudByPage && logicalToRuntime.none { it >= 0 }) return false
        val startLogicalIndex = BreezeContentDigest.findLogicalIndexForRuntimeParagraph(
            logicalToRuntime = logicalToRuntime,
            runtimeIndex = firstIndex,
        )
        if (startLogicalIndex < 0) return false
        val firstRawParagraph = paragraphsSnapshot.getOrNull(firstIndex).orEmpty()
        val logicalStartOffset = (
            initialTrimOffset - BreezeContentDigest.leadingTrimLength(firstRawParagraph)
            ).coerceAtLeast(0)
        val startIdx = BreezeContentDigest.resolveStartSegmentIndex(
            segments = segments,
            startParagraphIndex = startLogicalIndex,
            logicalTrimOffset = logicalStartOffset,
        )
        if (startIdx < 0) return false

        var playbackStarted = false
        for (i in startIdx until segments.size) {
            ensureSessionActive(sessionId)
            val seg = segments[i]
            // Pack segments are indexed by logical paragraph, while playback metadata and
            // progress use the runtime (`contentList`) index.
            val runtimeParagraphIndex = if (seg.paragraphIndex in logicalToRuntime.indices) {
                logicalToRuntime[seg.paragraphIndex]
            } else {
                -1
            }
            val mediaId = "$BREEZE_MEDIA_PREFIX$sessionId:pack:$i"
            val rawParagraph = if (runtimeParagraphIndex >= 0) {
                paragraphsSnapshot.getOrNull(runtimeParagraphIndex).orEmpty()
            } else {
                ""
            }
            val indent = BreezeContentDigest.leadingTrimLength(rawParagraph)
            val rawCharOffset = if (runtimeParagraphIndex >= 0) {
                (seg.charOffsetInParagraph + indent).coerceIn(0, rawParagraph.length)
            } else {
                0
            }
            val rawCharLen = if (runtimeParagraphIndex >= 0) {
                seg.charLength.coerceIn(0, (rawParagraph.length - rawCharOffset).coerceAtLeast(0))
            } else {
                0
            }

            segmentMetaMap[mediaId] = SegmentPlaybackMeta(
                sessionId = sessionId,
                paragraphIndex = runtimeParagraphIndex,
                isLastInParagraph = if (runtimeParagraphIndex < 0) false else seg.isLastInParagraph,
                charOffsetInParagraph = rawCharOffset,
                charLength = rawCharLen,
                speaker = seg.speaker.ifBlank {
                    if (seg.isDialogue) "人物对白" else "旁白"
                },
                emotion = seg.emotion,
                voiceName = seg.voiceName,
                bookHash = pack.manifest.bookHash,
                contentDigest = pack.manifest.contentDigest,
            )

            val itemsToEnqueue = ArrayList<MediaItem>(2)
            itemsToEnqueue.add(
                MediaItem.Builder()
                    .setUri(Uri.fromFile(pack.segmentFile(seg)))
                    .setMediaId(mediaId)
                    .build(),
            )
            if (i < segments.lastIndex) {
                val pauseMs = seg.pauseAfterMs.coerceAtLeast(0)
                if (pauseMs > 0) {
                    // Local-only: packs are prefetched with their 48 kHz silence opus files,
                    // so never block playback start on a network probe.
                    val pauseFile = BreezeChapterPackStore.instance.getSilenceOpusFile(pauseMs)
                        ?: BreezeChapterPackStore.instance.getOrCreateSilenceWavFile(pauseMs) {
                            generateSilentWavBytes(pauseMs)
                        }
                    itemsToEnqueue.add(
                        MediaItem.Builder()
                            .setUri(Uri.fromFile(pauseFile))
                            .setMediaId("$BREEZE_PAUSE_PREFIX$sessionId:$pauseMs")
                            .build(),
                    )
                }
            }
            enqueueItemsWithBackpressure(sessionId, itemsToEnqueue)
            if (!playbackStarted) {
                playbackStarted = true
                onPlaybackStarted()
            }
        }
        return true
    }

    private suspend fun enqueueItemsWithBackpressure(sessionId: Long, items: List<MediaItem>) {
        while (true) {
            currentCoroutineContext().ensureActive()
            ensureSessionActive(sessionId)
            if (pause) {
                delay(800L)
                continue
            }
            val hasSpace = withContext(Main) {
                if (!isSessionActive(sessionId)) return@withContext false
                trimPlayedMediaItems()
                exoPlayer.mediaItemCount + items.size <= MAX_BREEZE_QUEUE_ITEMS
            }
            if (hasSpace) break
            delay(80L)
        }
        withContext(Main) {
            if (!isSessionActive(sessionId)) return@withContext
            items.forEach(exoPlayer::addMediaItem)
            if (exoPlayer.playbackState == Player.STATE_IDLE) {
                exoPlayer.prepare()
            }
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED &&
            !timeline.isEmpty &&
            exoPlayer.playbackState == Player.STATE_IDLE
        ) {
            exoPlayer.prepare()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_BUFFERING -> {
                BreezePlaybackTracker.update { it.copy(isBuffering = true) }
            }

            Player.STATE_READY -> {
                if (pause) return
                val current = exoPlayer.currentMediaItem ?: return
                if (!isCurrentSessionMediaItem(current)) return
                applyLocalPlaybackSpeed()
                exoPlayer.play()
                BreezePlaybackTracker.update { it.copy(isBuffering = false) }
                if (!isPauseMediaItem(current)) {
                    updateCurrentPlaybackTracking()
                }
            }

            Player.STATE_ENDED -> {
                val current = exoPlayer.currentMediaItem
                if (current != null && !isCurrentSessionMediaItem(current)) return
                playErrorCount = 0
                val meta = current?.let { segmentMetaMap[it.mediaId] }
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
                if (meta != null && meta.isLastInParagraph) {
                    advanceAfterParagraph(meta.paragraphIndex)
                } else {
                    advanceAfterParagraph(nowSpeak)
                }
            }

            Player.STATE_IDLE -> Unit
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
        if (!isCurrentSessionMediaItem(mediaItem)) return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            playErrorCount = 0
        }
        trimPlayedMediaItems()
        if (isPauseMediaItem(mediaItem)) return

        val meta = mediaItem?.let { segmentMetaMap[it.mediaId] }
        if (meta != null) {
            val prevParagraph = meta.paragraphIndex - 1
            if (prevParagraph > completedParagraphUpTo.get() && prevParagraph >= 0) {
                advanceAfterParagraph(prevParagraph)
            }
        }
        updateCurrentPlaybackTracking()
    }

    override fun onPlayerError(error: PlaybackException) {
        val item = exoPlayer.currentMediaItem ?: return
        if (!isCurrentSessionMediaItem(item)) return
        trimPlayedMediaItems()
        if (isPauseMediaItem(item)) {
            if (exoPlayer.hasNextMediaItem()) {
                exoPlayer.seekToNextMediaItem()
                exoPlayer.prepare()
            }
            return
        }
        playErrorCount++
        AppLog.put("Breeze 播放器出错 ($playErrorCount): ${error.localizedMessage}", error)
        if (playErrorCount >= 4) {
            toastOnUi("Breeze 连续播放错误，已暂停")
            pauseReadAloud()
        } else if (exoPlayer.hasNextMediaItem()) {
            exoPlayer.seekToNextMediaItem()
            exoPlayer.prepare()
        } else {
            exoPlayer.clearMediaItems()
            advanceAfterParagraph(nowSpeak)
        }
    }

    private fun updateCurrentPlaybackTracking() {
        playIndexJob?.cancel()
        val current = exoPlayer.currentMediaItem ?: return
        val meta = segmentMetaMap[current.mediaId] ?: return
        if (!isSessionActive(meta.sessionId)) return

        BreezePlaybackTracker.update {
            it.copy(
                state = BreezePlaybackState.PLAYING,
                isRunning = true,
                isBuffering = false,
                speaker = meta.speaker,
                emotion = meta.emotion,
                voiceName = meta.voiceName,
                chapterTitle = textChapter?.chapter?.title.orEmpty(),
                bookHash = meta.bookHash,
                contentDigest = meta.contentDigest,
                message = null,
            )
        }

        // Chapter-title announcements (paragraphIndex == -1) must not move reading progress.
        if (meta.paragraphIndex < 0) return

        if (paragraphMode) {
            if (!pause) {
                paragraphStarted(meta.paragraphIndex)
            }
            return
        }

        val chapter = textChapter ?: return
        val paragraphBase = readAloudNumber - paragraphStartPos
        val segStartPos = (paragraphBase + meta.charOffsetInParagraph).coerceAtLeast(0)
        upTtsProgress(segStartPos)

        val durationMs = exoPlayer.duration
        if (durationMs <= 0 || meta.charLength <= 0) return

        playIndexJob = lifecycleScope.launch {
            val stepMs = (durationMs / meta.charLength.toFloat()).coerceAtLeast(25f).toLong()
            val startOffset = (meta.charLength * exoPlayer.currentPosition / durationMs)
                .toInt()
                .coerceIn(0, meta.charLength)
            for (i in startOffset..meta.charLength) {
                val globalPos = segStartPos + i
                if (pageIndex + 1 < chapter.pageSize && globalPos > chapter.getReadLength(pageIndex + 1)) {
                    pageIndex++
                    ReadBook.moveToNextPage(syncReadAloudFollow = true)
                    upTtsProgress(globalPos)
                }
                delay(stepMs)
            }
        }
    }

    private fun advanceAfterParagraph(finishedParagraphIndex: Int) {
        if (finishedParagraphIndex <= completedParagraphUpTo.get()) return
        completedParagraphUpTo.set(finishedParagraphIndex)

        if (paragraphMode) {
            paragraphFinished(finishedParagraphIndex)
            return
        }

        val currentLen = contentList.getOrNull(finishedParagraphIndex)?.length ?: 0
        readAloudNumber += currentLen + 1 - paragraphStartPos
        paragraphStartPos = 0
        if (finishedParagraphIndex < contentList.lastIndex) {
            nowSpeak = finishedParagraphIndex + 1
        } else {
            nextChapter(auto = true)
        }
    }

    private fun trimPlayedMediaItems() {
        val currentIndex = exoPlayer.currentMediaItemIndex
        if (currentIndex > 0) {
            for (i in 0 until currentIndex) {
                segmentMetaMap.remove(exoPlayer.getMediaItemAt(i).mediaId)
            }
            exoPlayer.removeMediaItems(0, currentIndex)
        }
    }

    private fun isPauseMediaItem(mediaItem: MediaItem?): Boolean {
        return mediaItem?.mediaId?.startsWith(BREEZE_PAUSE_PREFIX) == true
    }

    private fun isCurrentSessionMediaItem(mediaItem: MediaItem?): Boolean {
        val id = mediaItem?.mediaId ?: return false
        val sessionPart = when {
            id.startsWith(BREEZE_MEDIA_PREFIX) -> id.removePrefix(BREEZE_MEDIA_PREFIX)
            id.startsWith(BREEZE_PAUSE_PREFIX) -> id.removePrefix(BREEZE_PAUSE_PREFIX)
            else -> return false
        }
        val sessionId = sessionPart.substringBefore(':').toLongOrNull() ?: return false
        return isSessionActive(sessionId)
    }

    private fun invalidatePlaybackSession() {
        playbackSessionId.incrementAndGet()
    }

    private fun cancelJobs() {
        producerJob?.cancel()
        producerJob = null
    }

    private fun isSessionActive(sessionId: Long): Boolean = playbackSessionId.get() == sessionId

    private fun ensureSessionActive(sessionId: Long) {
        if (!isSessionActive(sessionId)) {
            throw CancellationException("Breeze playback session changed")
        }
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? {
        return servicePendingIntent<BreezeReadAloudService>(actionStr)
    }
}
