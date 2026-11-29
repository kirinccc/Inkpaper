package io.legado.app.inkpaper.tts

import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stage 4 regression tests: cross-book pack accounting plus the selection rules shared by
 * Studio pack sync and the Wi-Fi silent prefetch hook.
 */
class BreezeStage4Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val bookA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val bookB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    @Test
    fun `listAllBookStats_and_totalPackBytes_aggregateAcrossBooks`() {
        val rootDir = tempFolder.newFolder("breeze_packs")
        val store = BreezeChapterPackStore { rootDir }

        // Book A: two small packs. Book B: two larger packs.
        savePack(store, bookA, "1111111111111111", chapterIndex = 0, audioBytes = 32)
        savePack(store, bookA, "2222222222222222", chapterIndex = 1, audioBytes = 32)
        savePack(store, bookB, "3333333333333333", chapterIndex = 0, audioBytes = 512)
        savePack(store, bookB, "4444444444444444", chapterIndex = 1, audioBytes = 512)

        val stats = store.listAllBookStats()
        assertEquals(2, stats.size)
        assertEquals("largest book first", listOf(bookB, bookA), stats.map { it.bookHash })
        assertTrue(stats[0].totalBytes > stats[1].totalBytes)
        assertEquals(2, stats[0].chapterCount)
        assertEquals(2, stats[1].chapterCount)
        assertEquals(store.bookStats(bookA).totalBytes, stats[1].totalBytes)
        assertEquals(store.bookStats(bookB).totalBytes, stats[0].totalBytes)
        assertEquals(stats.sumOf { it.totalBytes }, store.totalPackBytes())

        assertEquals(2, store.deleteBookPacks(bookA))
        assertEquals(listOf(bookB), store.listAllBookStats().map { it.bookHash })
        assertEquals(store.bookStats(bookB).totalBytes, store.totalPackBytes())
    }

    @Test
    fun `selectChaptersForSync_picksNewAndNewerPackVersionsOnly`() {
        val localVersions = mapOf(
            "aaaa0001" to 3L,
            "aaaa0002" to 5L,
            "aaaa0003" to 5L,
            "aaaa0004" to 1L,
            "aaaa0005" to 1L,
            "aaaa0006" to 7L,
        )
        val statuses = listOf(
            // Newer than the local pack, listed out of chapter order on purpose.
            status(6, "aaaa0001", packVersion = 4L),
            // Older than the local pack: never downgrade.
            status(2, "aaaa0002", packVersion = 4L),
            // Same version as the local pack: already up to date.
            status(4, "aaaa0003", packVersion = 5L),
            status(1, "aaaa0004", packVersion = 9L),
            // Not finished downloading yet.
            status(3, "aaaa0005", state = "pending", packVersion = 9L),
            status(5, "aaaa0006", state = "directing", packVersion = 9L),
            // Failed jobs and packs without a digest are never downloadable.
            status(7, "aaaa0007", state = "failed", packVersion = 9L),
            status(8, "", packVersion = 9L),
            // A never-generated pack is not "newer" than an absent local pack.
            status(9, "aaaa0009", packVersion = 0L),
        )

        val selected = selectChaptersForSync(statuses) { localVersions[it] ?: 0L }

        assertEquals(listOf("aaaa0004", "aaaa0001"), selected.map { it.contentDigest })
        assertEquals(listOf(1, 6), selected.map { it.chapterIndex })
    }

    @Test
    fun `selectWifiPrefetchTargets_limitsToNextFiveReadyUpdatedChapters`() {
        val localVersions = mapOf(
            "bbbb0011" to 2L,
            "bbbb0012" to 5L,
            "bbbb0013" to 1L,
            "bbbb0014" to 1L,
            "bbbb0015" to 1L,
        )
        val statuses = listOf(
            // Already read / current chapter: outside the forward window.
            status(9, "bbbb0009", packVersion = 9L),
            status(10, "bbbb0010", packVersion = 9L),
            // 11..15 is the five-chapter window; both ends are inclusive.
            status(11, "bbbb0011", packVersion = 5L),
            // Already latest locally.
            status(12, "bbbb0012", packVersion = 5L),
            status(13, "bbbb0013", packVersion = 3L),
            // Still being generated.
            status(14, "bbbb0014", state = "pending", packVersion = 9L),
            status(15, "bbbb0015", packVersion = 4L),
            // One chapter past the window.
            status(16, "bbbb0016", packVersion = 9L),
        )

        val targets = selectWifiPrefetchTargets(statuses, currentChapterIndex = 10) {
            localVersions[it] ?: 0L
        }

        assertEquals(listOf(11, 13, 15), targets.map { it.chapterIndex })
    }

    // ------------------------------------------------------------------------ helpers

    private fun status(
        chapterIndex: Int,
        contentDigest: String,
        state: String = "ready",
        packVersion: Long = 1L,
    ) = StudioChapterStatus(
        contentDigest = contentDigest,
        chapterIndex = chapterIndex,
        chapterUrl = "https://example.com/chapter/$chapterIndex",
        chapterTitle = "第${chapterIndex + 1}章",
        status = state,
        packVersion = packVersion,
    )

    private fun savePack(
        store: BreezeChapterPackStore,
        bookHash: String,
        contentDigest: String,
        chapterIndex: Int,
        packVersion: Long = 1L,
        audioBytes: Int = 64,
    ) {
        store.savePackFromZip(
            bookHash = bookHash,
            contentDigest = contentDigest,
            zipStream = ByteArrayInputStream(
                buildZip(manifest(bookHash, contentDigest, chapterIndex, packVersion), audioBytes),
            ),
        )
    }

    private fun manifest(
        bookHash: String,
        contentDigest: String,
        chapterIndex: Int,
        packVersion: Long,
    ) = ChapterAudioManifest(
        schemaVersion = 1,
        packVersion = packVersion,
        bookUrl = "https://example.com/book/$bookHash",
        bookHash = bookHash,
        chapterUrl = "https://example.com/chapter/$chapterIndex",
        chapterIndex = chapterIndex,
        chapterTitle = "第${chapterIndex + 1}章",
        contentDigest = contentDigest,
        includesTitle = true,
        offsetEncoding = "utf16",
        audioCodec = "opus",
        sampleRate = 48000,
        ttsProvider = "breeze",
        segments = listOf(
            ChapterPackSegment(
                segmentId = "seg_000",
                paragraphIndex = -1,
                segmentIndex = 0,
                isLastInParagraph = true,
                charOffsetInParagraph = 0,
                charLength = 4,
                text = "第一章",
                ttsText = "第一章",
                audioFile = "seg_000.opus",
                durationMs = 1200,
                pauseAfterMs = 320,
            ),
        ),
    )

    private fun buildZip(manifest: ChapterAudioManifest, audioBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(BreezeChapterPackStore.MANIFEST_FILE_NAME))
            zip.write(GSON.toJson(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            manifest.segments.forEachIndexed { index, segment ->
                zip.putNextEntry(ZipEntry(segment.audioFile))
                zip.write(ByteArray(audioBytes) { (index + 1).toByte() })
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
