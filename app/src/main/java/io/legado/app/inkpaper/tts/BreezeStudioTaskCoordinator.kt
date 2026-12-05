package io.legado.app.inkpaper.tts

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.inkpaper.util.inkExceptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

enum class StudioTaskKind { NONE, PUSH, SYNC_BOOK, SYNC_ALL }

enum class StudioTaskStatus { IDLE, RUNNING, COMPLETED, CANCELLED, FAILED }

data class StudioTaskUiState(
    val status: StudioTaskStatus = StudioTaskStatus.IDLE,
    val kind: StudioTaskKind = StudioTaskKind.NONE,
    val bookHash: String = "",
    val bookTitle: String = "",
    val current: Int = 0,
    val total: Int = 0,
    val submitted: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val message: String = "",
    val completedVersion: Long = 0L,
) {
    val isRunning: Boolean get() = status == StudioTaskStatus.RUNNING
}

/**
 * Application-scoped owner of Studio push/sync jobs.
 *
 * The job lives in its own [SupervisorJob] scope instead of a screen `viewModelScope`, so
 * dismissing the Studio UI no longer aborts an in-flight push or pack download. The UI only
 * observes [state] and can resume the banner on the next screen.
 */
object BreezeStudioTaskCoordinator {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + inkExceptionHandler("BreezeStudioTask"),
    )
    private val _state = MutableStateFlow(StudioTaskUiState())
    val state: StateFlow<StudioTaskUiState> = _state.asStateFlow()
    private val activeJob = AtomicReference<Job?>(null)

    fun startPushUpcoming(book: Book, startChapterIndex: Int, count: Int): Boolean {
        return startTask(
            kind = StudioTaskKind.PUSH,
            bookHash = BreezeContentDigest.bookHash(book.bookUrl),
            bookTitle = book.name,
            total = count.coerceAtLeast(0),
        ) {
            val result = BreezePackManager.pushUpcomingChapters(
                book = book,
                startChapterIndex = startChapterIndex,
                count = count,
                onProgress = ::applyPushProgress,
            )
            finishTask(
                StudioTaskStatus.COMPLETED,
                "推送完成：提交 ${result.submittedCount} 章，跳过 ${result.skippedCount} 章，" +
                    "失败 ${result.failedCount} 章",
            )
        }
    }

    fun startPushSelectedChapters(
        book: Book,
        chapters: List<BookChapter>,
        skipRemoteHandled: Boolean,
    ): Boolean {
        return startTask(
            kind = StudioTaskKind.PUSH,
            bookHash = BreezeContentDigest.bookHash(book.bookUrl),
            bookTitle = book.name,
            total = chapters.count { !it.isVolume },
        ) {
            val result = BreezePackManager.pushSelectedChapters(
                book = book,
                chapters = chapters,
                skipRemoteHandled = skipRemoteHandled,
                onProgress = ::applyPushProgress,
            )
            finishTask(
                StudioTaskStatus.COMPLETED,
                "推送完成：提交 ${result.submittedCount} 章，跳过 ${result.skippedCount} 章，" +
                    "失败 ${result.failedCount} 章",
            )
        }
    }

    fun startSyncBook(bookHash: String, bookTitle: String): Boolean {
        return startTask(
            kind = StudioTaskKind.SYNC_BOOK,
            bookHash = bookHash,
            bookTitle = bookTitle,
            total = 0,
        ) {
            val result = BreezePackManager.syncReadyPacksByHash(
                bookHash = bookHash,
                onProgress = { processed, total ->
                    _state.update { it.copy(current = processed, total = total) }
                },
            )
            val summary = result.getOrNull()
            if (summary == null) {
                finishTask(
                    StudioTaskStatus.FAILED,
                    result.exceptionOrNull()?.message ?: "同步失败",
                )
            } else {
                finishTask(
                    StudioTaskStatus.COMPLETED,
                    "同步完成：下载 ${summary.downloadedCount} 章，已是最新 ${summary.upToDateCount} 章，" +
                        "失败 ${summary.failedCount} 章",
                )
            }
        }
    }

    fun startSyncAllReadyBooks(books: List<StudioBookSummary>): Boolean {
        return startTask(
            kind = StudioTaskKind.SYNC_ALL,
            bookHash = "",
            bookTitle = "",
            total = books.size,
        ) {
            val result = BreezePackManager.syncAllReadyBooks(
                books = books,
                onProgress = { bookIndex, totalBooks, title ->
                    _state.update {
                        it.copy(current = bookIndex, total = totalBooks, bookTitle = title)
                    }
                },
            )
            finishTask(
                StudioTaskStatus.COMPLETED,
                "批量同步完成：成功 ${result.syncedBooks} 本，失败 ${result.failedBooks} 本，" +
                    "下载 ${result.downloadedChapters} 章，失败 ${result.failedChapters} 章",
            )
        }
    }

    fun cancelCurrentTask() {
        activeJob.get()?.cancel()
    }

    fun dismissBanner() {
        if (_state.value.isRunning) return
        _state.update { StudioTaskUiState(completedVersion = it.completedVersion) }
    }

    private fun applyPushProgress(progress: BatchPushProgress) {
        _state.update {
            it.copy(
                current = progress.current,
                total = progress.total,
                submitted = progress.submitted,
                skipped = progress.skipped,
                failed = progress.failed,
            )
        }
    }

    private fun finishTask(status: StudioTaskStatus, message: String) {
        _state.update {
            it.copy(
                status = status,
                message = message,
                completedVersion = it.completedVersion + 1,
            )
        }
    }

    private fun startTask(
        kind: StudioTaskKind,
        bookHash: String,
        bookTitle: String,
        total: Int,
        block: suspend () -> Unit,
    ): Boolean = synchronized(this) {
        if (_state.value.isRunning) return@synchronized false
        if (activeJob.get()?.isActive == true) return@synchronized false
        if (!BreezeTtsConfig.hasStudioUrl()) {
            _state.update {
                it.copy(
                    status = StudioTaskStatus.FAILED,
                    kind = kind,
                    bookHash = bookHash,
                    bookTitle = bookTitle,
                    current = 0,
                    total = total,
                    submitted = 0,
                    skipped = 0,
                    failed = 0,
                    message = "请先配置 PC Studio 局域网地址",
                    completedVersion = it.completedVersion + 1,
                )
            }
            return@synchronized false
        }
        _state.update {
            StudioTaskUiState(
                status = StudioTaskStatus.RUNNING,
                kind = kind,
                bookHash = bookHash,
                bookTitle = bookTitle,
                total = total,
                completedVersion = it.completedVersion,
            )
        }
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                val current = _state.value
                val message = when (current.kind) {
                    StudioTaskKind.PUSH ->
                        "已取消（已提交 ${current.submitted} 章，跳过 ${current.skipped} 章）"
                    else -> "已取消"
                }
                finishTask(StudioTaskStatus.CANCELLED, message)
                throw e
            } catch (e: Throwable) {
                finishTask(StudioTaskStatus.FAILED, e.message ?: "任务失败")
            } finally {
                activeJob.compareAndSet(job, null)
            }
        }
        activeJob.set(job)
        job.start()
        true
    }
}
