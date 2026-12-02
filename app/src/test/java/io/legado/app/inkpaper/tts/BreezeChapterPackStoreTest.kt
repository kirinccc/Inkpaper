package io.legado.app.inkpaper.tts

import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BreezeChapterPackStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val bookHash = "0123456789abcdef0123456789abcdef"
    private val contentDigest = "0123456789abcdef"

    private lateinit var rootDir: File
    private lateinit var store: BreezeChapterPackStore

    @Before
    fun setUp() {
        rootDir = tempFolder.newFolder("breeze_packs")
        store = BreezeChapterPackStore { rootDir }
    }

    @Test
    fun `save pack from zip extracts manifest and segments atomically`() {
        val manifest = manifest(contentDigest)
        val zip = buildZip(manifest)

        val pack = store.savePackFromZip(bookHash, contentDigest, ByteArrayInputStream(zip))

        assertEquals(3, pack.manifest.segments.size)
        assertEquals("第一章 风起", pack.manifest.chapterTitle)
        assertEquals(7L, pack.manifest.packVersion)
        assertEquals(bookHash, pack.manifest.bookHash)
        assertEquals(contentDigest, pack.manifest.contentDigest)
        assertEquals(3, pack.manifest.segments.size)
        assertTrue(pack.segmentFile(pack.manifest.segments[0]).isFile)
        assertTrue(pack.segmentFile(pack.manifest.segments[1]).length() > 0L)

        assertTrue(store.hasValidPack(bookHash, contentDigest))
        val loaded = store.loadPack(bookHash, contentDigest)
        assertNotNull(loaded)
        assertEquals(1, store.listBookPacks(bookHash).size)
        assertEquals(7L, store.getLocalPackVersion(bookHash, contentDigest))

        val bookDir = File(rootDir, bookHash)
        val leftoverTempDirs = bookDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(".tmp_") }
            .orEmpty()
        assertTrue(leftoverTempDirs.isEmpty())
    }

    @Test
    fun `save pack from zip rejects zip slip entries`() {
        val manifest = manifest(contentDigest)
        val zip = buildZip(manifest, "../evil.opus" to byteArrayOf(1, 2, 3))

        assertThrows(IOException::class.java) {
            store.savePackFromZip(bookHash, contentDigest, ByteArrayInputStream(zip))
        }

        assertFalse(File(rootDir, "evil.opus").exists())
        assertFalse(File(File(rootDir, bookHash), "evil.opus").exists())
        assertFalse(File(rootDir.parentFile, "evil.opus").exists())
        assertFalse(store.hasValidPack(bookHash, contentDigest))
        val leftoverTempDirs = File(rootDir, bookHash).listFiles()
            ?.filter { it.isDirectory && it.name.startsWith(".tmp_") }
            .orEmpty()
        assertTrue(leftoverTempDirs.isEmpty())
    }

    @Test
    fun `silence wav is created once and reused from cache`() {
        var providerCalls = 0
        val provider = {
            providerCalls++
            byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00)
        }

        val first = store.getOrCreateSilenceWavFile(240, provider)
        assertEquals(File(File(rootDir, "_silence"), "pause_240.wav"), first)
        assertTrue(first.isFile)
        assertTrue(first.length() > 0L)
        assertEquals(1, providerCalls)

        val second = store.getOrCreateSilenceWavFile(240, provider)
        assertEquals(first, second)
        assertEquals(1, providerCalls)
    }

    @Test
    fun `silence opus is written into silence directory`() {
        val saved = store.saveSilenceOpus(320, byteArrayOf(0x4F, 0x67, 0x67, 0x53))

        assertEquals(File(File(rootDir, "_silence"), "pause_320.opus"), saved)
        assertTrue(saved.isFile)
        assertTrue(saved.length() > 0L)
    }

    @Test
    fun `silence files do not affect book stats or deletion`() {
        store.savePackFromZip(
            bookHash,
            contentDigest,
            ByteArrayInputStream(buildZip(manifest(contentDigest))),
        )
        val wav = store.getOrCreateSilenceWavFile(240) { byteArrayOf(1, 2, 3, 4) }
        val opus = store.saveSilenceOpus(320, byteArrayOf(0x4F, 0x67, 0x67, 0x53))

        val stats = store.listAllBookStats()
        assertEquals(1, stats.size)
        assertEquals(bookHash, stats[0].bookHash)

        assertEquals(1, store.deleteBookPacks(bookHash))
        assertTrue(wav.isFile)
        assertTrue(opus.isFile)
        assertTrue(File(rootDir, "_silence").isDirectory)
    }

    @Test
    fun `book stats and delete book packs work accurately`() {
        val otherDigest = "abcdef0123456789"
        store.savePackFromZip(
            bookHash,
            contentDigest,
            ByteArrayInputStream(buildZip(manifest(contentDigest, packVersion = 7L))),
        )
        store.savePackFromZip(
            bookHash,
            otherDigest,
            ByteArrayInputStream(buildZip(manifest(otherDigest, packVersion = 3L))),
        )

        val stats = store.bookStats(bookHash)
        assertEquals(bookHash, stats.bookHash)
        assertEquals(2, stats.chapterCount)
        assertTrue(stats.totalBytes > 0L)
        assertEquals(2, store.listBookPacks(bookHash).size)

        assertEquals(2, store.deleteBookPacks(bookHash))
        assertEquals(0, store.bookStats(bookHash).chapterCount)
        assertEquals(0L, store.bookStats(bookHash).totalBytes)
        assertEquals(0, store.deleteBookPacks(bookHash))
        assertFalse(store.hasValidPack(bookHash, contentDigest))
        assertFalse(store.hasValidPack(bookHash, otherDigest))
    }

    @Test
    fun `silence opus cache round trips`() {
        assertNull(store.getSilenceOpusFile(320))
        val saved = store.saveSilenceOpus(320, byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        assertTrue(saved.isFile)
        assertEquals(saved, store.getSilenceOpusFile(320))
        assertTrue(saved.absolutePath.endsWith("pause_320.opus"))
    }

    private fun manifest(
        digest: String,
        packVersion: Long = 7L,
    ): ChapterAudioManifest {
        return ChapterAudioManifest(
            schemaVersion = 1,
            packVersion = packVersion,
            bookUrl = "https://example.com/book/1",
            bookHash = bookHash,
            chapterUrl = "https://example.com/chapter/1",
            chapterIndex = 0,
            chapterTitle = "第一章 风起",
            contentDigest = digest,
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
                    charLength = 6,
                    text = "第一章 风起",
                    ttsText = "第一章 风起",
                    audioFile = "seg_000.opus",
                    durationMs = 1200,
                    pauseAfterMs = 320,
                ),
                ChapterPackSegment(
                    segmentId = "seg_001",
                    paragraphIndex = 0,
                    segmentIndex = 0,
                    isLastInParagraph = false,
                    charOffsetInParagraph = 0,
                    charLength = 4,
                    text = "山雨欲来。",
                    ttsText = "山雨欲来。",
                    audioFile = "seg_001.opus",
                    durationMs = 2000,
                    pauseAfterMs = 120,
                ),
                ChapterPackSegment(
                    segmentId = "seg_002",
                    paragraphIndex = 0,
                    segmentIndex = 1,
                    isLastInParagraph = true,
                    charOffsetInParagraph = 4,
                    charLength = 4,
                    text = "风满楼。",
                    ttsText = "风满楼。",
                    audioFile = "seg_002.opus",
                    durationMs = 2000,
                    pauseAfterMs = 320,
                ),
            ),
        )
    }

    private fun buildZip(
        manifest: ChapterAudioManifest,
        vararg extraEntries: Pair<String, ByteArray>,
    ): ByteArray {
        val entries = ArrayList<Pair<String, ByteArray>>()
        entries.add("manifest.json" to GSON.toJson(manifest).toByteArray(Charsets.UTF_8))
        manifest.segments.forEachIndexed { index, segment ->
            entries.add(segment.audioFile to ByteArray(64) { (index + 1).toByte() })
        }
        entries.addAll(extraEntries)

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
