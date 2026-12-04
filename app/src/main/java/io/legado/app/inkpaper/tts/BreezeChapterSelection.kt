package io.legado.app.inkpaper.tts

/**
 * Pure-JVM chapter badge / range-selection logic shared by the Studio book screen.
 *
 * STRICT: no Android or Compose imports here — the algorithms must stay unit-testable
 * on the plain JVM.
 */
enum class ChapterSyncBadge {
    LOCAL_CACHED,
    PC_READY,
    PC_SYNTHESIZING,
    PC_FAILED,
    NONE,
}

internal fun isRemoteStatusSynthesizing(rawStatus: String): Boolean =
    rawStatus.trim().lowercase() in setOf("pending", "directing", "synthesizing", "queued", "running")

internal fun isRemoteStatusReady(rawStatus: String): Boolean =
    rawStatus.trim().lowercase() == "ready"

internal fun isRemoteStatusFailed(rawStatus: String): Boolean =
    rawStatus.trim().lowercase() == "failed"

internal fun ChapterSyncBadge.isAlreadyHandledForPush(): Boolean =
    this == ChapterSyncBadge.LOCAL_CACHED ||
        this == ChapterSyncBadge.PC_READY ||
        this == ChapterSyncBadge.PC_SYNTHESIZING

/** Remote badge priority used when several statuses share one chapter index. */
private fun ChapterSyncBadge.remotePriority(): Int = when (this) {
    ChapterSyncBadge.PC_READY -> 3
    ChapterSyncBadge.PC_SYNTHESIZING -> 2
    ChapterSyncBadge.PC_FAILED -> 1
    else -> 0
}

internal fun resolveChapterBadges(
    chapterIndices: Collection<Int>,
    localCachedChapterIndices: Set<Int>,
    remoteStatuses: List<StudioChapterStatus>,
): Map<Int, ChapterSyncBadge> {
    val remoteBadgeByIndex = HashMap<Int, ChapterSyncBadge>()
    for (remote in remoteStatuses) {
        val badge = when {
            isRemoteStatusReady(remote.status) -> ChapterSyncBadge.PC_READY
            isRemoteStatusSynthesizing(remote.status) -> ChapterSyncBadge.PC_SYNTHESIZING
            isRemoteStatusFailed(remote.status) -> ChapterSyncBadge.PC_FAILED
            else -> continue
        }
        val existing = remoteBadgeByIndex[remote.chapterIndex]
        if (existing == null || badge.remotePriority() > existing.remotePriority()) {
            remoteBadgeByIndex[remote.chapterIndex] = badge
        }
    }
    val badges = LinkedHashMap<Int, ChapterSyncBadge>()
    for (idx in chapterIndices) {
        badges[idx] = when {
            idx in localCachedChapterIndices -> ChapterSyncBadge.LOCAL_CACHED
            else -> remoteBadgeByIndex[idx] ?: ChapterSyncBadge.NONE
        }
    }
    return badges
}

data class SelectableChapterRef(
    val chapterIndex: Int,
    val isVolume: Boolean,
)

internal fun selectChapterRangeByDisplayOrder(
    chapters: List<SelectableChapterRef>,
    startOrdinal: Int,
    endOrdinal: Int,
    skipHandled: Boolean,
    badges: Map<Int, ChapterSyncBadge>,
): Set<Int> {
    val normalChapters = chapters.filter { !it.isVolume }
    if (normalChapters.isEmpty()) return emptySet()
    val rawLo = minOf(startOrdinal, endOrdinal)
    val rawHi = maxOf(startOrdinal, endOrdinal)
    val lo = rawLo.coerceIn(1, normalChapters.size)
    val hi = rawHi.coerceIn(1, normalChapters.size)
    return normalChapters.subList(lo - 1, hi)
        .filter { !skipHandled || badges[it.chapterIndex]?.isAlreadyHandledForPush() != true }
        .map { it.chapterIndex }
        .toSet()
}

internal fun selectChapterRangeByIndex(
    chapters: List<SelectableChapterRef>,
    anchorStartIndex: Int,
    anchorEndIndex: Int,
    skipHandled: Boolean,
    badges: Map<Int, ChapterSyncBadge>,
): Set<Int> {
    val lo = minOf(anchorStartIndex, anchorEndIndex)
    val hi = maxOf(anchorStartIndex, anchorEndIndex)
    return chapters
        .filter { !it.isVolume && it.chapterIndex in lo..hi }
        .filter { !skipHandled || badges[it.chapterIndex]?.isAlreadyHandledForPush() != true }
        .map { it.chapterIndex }
        .toSet()
}
