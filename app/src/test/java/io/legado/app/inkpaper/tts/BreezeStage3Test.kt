package io.legado.app.inkpaper.tts

import io.legado.app.service.canApplySegmentHotSwap
import io.legado.app.utils.GSON
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stage 3 regression tests: cast persistence/profile isolation, single-segment pack
 * replacement and the race guard used by the ExoPlayer hot swap.
 */
class BreezeStage3Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val bookHash = "0123456789abcdef0123456789abcdef"
    private val contentDigest = "0123456789abcdef"

    private fun voice(voiceId: String, name: String, gender: String = "U") =
        BreezeVoiceProfile(voiceId = voiceId, name = name, gender = gender)

    // ---------------------------------------------------------------- BreezeCastStore

    @Test
    fun `cast store persists lastSeenChapterIndex and keeps legacy json readable`() {
        val castDir = tempFolder.newFolder("cast_persist")
        val bookUrl = "https://example.com/book/stage3"
        val store = BreezeCastStore({ castDir }, { "" })
        store.saveVoiceCatalog(listOf(voice("v_lock", "锁定音色", "M")))
        store.assignCharacterVoice(bookUrl, "林凡", voice("v_lock", "锁定音色", "M"), chapterIndex = 7)

        val reloaded = BreezeCastStore({ castDir }, { "" })
        val persisted = reloaded.getBookCast(bookUrl).first { it.name == "林凡" }
        assertEquals(7, persisted.lastSeenChapterIndex)
        assertTrue(persisted.lockedByUser)
        assertEquals("v_lock", persisted.voiceId)

        // Pre-Stage-3 cast files have no `lastSeenChapterIndex` member at all.
        val castFile = castDir.listFiles()
            ?.first { it.name.startsWith("book_") && it.name.endsWith(".json") }
            ?: error("cast file was not written")
        castFile.writeText(
            """[{"name":"旧角色","gender":"M","voiceId":"v_lock","voiceName":"锁定音色","lineCount":3}]""",
            Charsets.UTF_8,
        )
        val legacyStore = BreezeCastStore({ castDir }, { "" })
        val legacyEntry = legacyStore.getBookCast(bookUrl).first { it.name == "旧角色" }
        assertEquals("旧角色", legacyEntry.name)
        assertEquals(3, legacyEntry.lineCount)
        assertEquals("v_lock", legacyEntry.voiceId)
        assertFalse(legacyEntry.lockedByUser)
        // The model sentinel for "never seen in any chapter" is -1. Reading a legacy file
        // without the member must never surface a bogus positive chapter index.
        assertEquals(-1, CharacterCastEntry(name = "旧角色").lastSeenChapterIndex)
        assertTrue(legacyEntry.lastSeenChapterIndex <= 0)
    }

    @Test
    fun `cast store isolates cloud and local studio catalogs and cast files`() {
        val castDir = tempFolder.newFolder("cast_profiles")
        val bookUrl = "https://example.com/book/profiles"
        val cloud = BreezeCastStore({ castDir }, { "cloud" })
        val local = BreezeCastStore({ castDir }, { "local_studio" })

        cloud.saveVoiceCatalog(listOf(voice("cloud_v", "云端音色", "M")))
        local.saveVoiceCatalog(listOf(voice("studio_v", "本地音色", "F")))

        assertEquals(listOf("cloud_v"), cloud.getVoiceCatalog().map { it.voiceId })
        assertEquals(listOf("studio_v"), local.getVoiceCatalog().map { it.voiceId })

        cloud.assignCharacterVoice(bookUrl, "林凡", cloud.getVoiceCatalog().first(), chapterIndex = 2)
        assertTrue(local.getBookCast(bookUrl).isEmpty())

        local.assignCharacterVoice(bookUrl, "苏清雪", local.getVoiceCatalog().first(), chapterIndex = 5)
        assertEquals(listOf("林凡"), cloud.getBookCast(bookUrl).map { it.name })
        assertEquals(listOf("苏清雪"), local.getBookCast(bookUrl).map { it.name })
        assertEquals("cloud_v", cloud.getBookCast(bookUrl).single().voiceId)
        assertEquals("studio_v", local.getBookCast(bookUrl).single().voiceId)

        val fileNames = castDir.listFiles()?.map { it.name }.orEmpty()
        assertTrue("cloud catalog", fileNames.contains("voices_catalog.json"))
        assertTrue("studio catalog", fileNames.contains("voices_catalog_local_studio.json"))
        assertTrue(
            "cloud cast",
            fileNames.any { it.startsWith("book_") && it.endsWith(".json") && !it.contains("_local_studio") },
        )
        assertTrue(
            "studio cast",
            fileNames.any { it.startsWith("book_") && it.endsWith("_local_studio.json") },
        )
    }

    @Test
    fun `merge remote cast keeps user locks and degrades dead cloud voices safely`() {
        val castDir = tempFolder.newFolder("cast_merge")
        val bookUrl = "https://example.com/book/merge"
        val store = BreezeCastStore({ castDir }, { BreezeBackendMode.LOCAL_STUDIO.id })
        store.saveVoiceCatalog(
            listOf(
                voice("v_narrator", "旁白", "U"),
                voice("v_lock", "锁定音色", "M"),
                voice("v_repl", "替补音色", "M"),
            ),
        )
        val validVoiceIds = setOf("v_narrator", "v_lock", "v_repl")

        val merged = store.mergeRemoteCast(
            bookUrl = bookUrl,
            remoteEntries = listOf(
                CharacterCastEntry(
                    name = "林凡",
                    gender = "M",
                    voiceId = "v_lock",
                    voiceName = "锁定音色",
                    lockedByUser = true,
                    lineCount = 4,
                    lastSeenChapterIndex = 3,
                ),
                CharacterCastEntry(
                    name = "旧角色",
                    gender = "M",
                    voiceId = "cloud_voice_gone",
                    voiceName = "云端旧音色",
                    lockedByUser = true,
                    lineCount = 1,
                    lastSeenChapterIndex = 1,
                ),
            ),
            validVoiceIds = validVoiceIds,
            defaultNarratorId = "v_narrator",
            defaultMaleId = "v_repl",
            defaultFemaleId = "",
            defaultElderId = "",
        )

        val locked = merged.first { it.name == "林凡" }
        assertTrue(locked.lockedByUser)
        assertEquals("v_lock", locked.voiceId)
        assertEquals("锁定音色", locked.voiceName)
        assertEquals(3, locked.lastSeenChapterIndex)

        val degraded = merged.first { it.name == "旧角色" }
        assertFalse("an unusable lock must be released", degraded.lockedByUser)
        assertNotEquals("cloud_voice_gone", degraded.voiceId)
        assertTrue("must re-pick from the local library", degraded.voiceId in validVoiceIds)
    }

    // ------------------------------------------------- BreezeChapterPackStore.replaceSegment

    @Test
    fun `replace segment audio rewrites one opus and the manifest atomically`() {
        val rootDir = tempFolder.newFolder("breeze_packs")
        val store = BreezeChapterPackStore { rootDir }
        store.savePackFromZip(
            bookHash = bookHash,
            contentDigest = contentDigest,
            zipStream = ByteArrayInputStream(buildZip(manifest())),
        )
        val original = requireNotNull(store.loadPack(bookHash, contentDigest))

        val untouchedFirst = original.segmentFile(original.manifest.segments[0]).readBytes()
        val untouchedLast = original.segmentFile(original.manifest.segments[2]).readBytes()
        val target = original.manifest.segments[1]
        val updatedSegment = target.copy(
            text = "山雨已来。",
            ttsText = "山雨已来。",
            charLength = 5,
            qualityFlag = "warn",
            qualityNote = "prosody",
        )
        val refreshedBytes = ByteArray(96) { (it + 7).toByte() }

        val pack = store.replaceSegmentAudioAndManifest(
            bookHash = bookHash,
            contentDigest = contentDigest,
            updatedSegment = updatedSegment,
            newPackVersion = 9L,
            opusBytes = refreshedBytes,
        )

        assertEquals(9L, pack.manifest.packVersion)
        assertEquals(1, pack.manifest.warnCount)
        assertEquals(3, pack.manifest.segments.size)
        assertEquals(updatedSegment, pack.manifest.segments[1])
        assertEquals(original.manifest.segments[0], pack.manifest.segments[0])
        assertEquals(original.manifest.segments[2], pack.manifest.segments[2])
        assertArrayEquals(refreshedBytes, pack.segmentFile(updatedSegment).readBytes())
        assertArrayEquals(untouchedFirst, pack.segmentFile(pack.manifest.segments[0]).readBytes())
        assertArrayEquals(untouchedLast, pack.segmentFile(pack.manifest.segments[2]).readBytes())

        val reloaded = requireNotNull(store.loadPack(bookHash, contentDigest))
        assertEquals(9L, reloaded.manifest.packVersion)
        assertEquals(1, reloaded.manifest.warnCount)
        assertEquals("第一章 风起", reloaded.manifest.chapterTitle)
        assertEquals(3, reloaded.manifest.segments.size)
        assertEquals(updatedSegment, reloaded.manifest.segments[1])
        assertEquals(original.manifest.segments[0], reloaded.manifest.segments[0])
        assertEquals(original.manifest.segments[2], reloaded.manifest.segments[2])
        assertArrayEquals(refreshedBytes, reloaded.segmentFile(updatedSegment).readBytes())
    }

    // ------------------------------------------------------------ hot swap race guard

    @Test
    fun `hot swap guard rejects stale sessions switched segments and out of range indices`() {
        val sessionId = 42L
        val mediaId = "breeze:42:pack:1"
        val segmentId = "seg_001"

        assertTrue(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, segmentId, segmentId, 1, 3,
            ),
        )
        // Last valid index is still applicable.
        assertTrue(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, segmentId, segmentId, 2, 3,
            ),
        )

        // The playback session was stopped/restarted while Studio was regenerating.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId + 1, sessionId, mediaId, mediaId, segmentId, segmentId, 1, 3,
            ),
        )
        // The user moved to the next sentence: mediaId and segmentId both changed.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId,
                sessionId,
                "breeze:42:pack:2",
                mediaId,
                "seg_002",
                segmentId,
                2,
                3,
            ),
        )
        // Same media item but the metadata now points at another segment.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, "seg_002", segmentId, 1, 3,
            ),
        )
        // The user moved back to the previous sentence.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId,
                sessionId,
                "breeze:42:pack:0",
                mediaId,
                "seg_000",
                segmentId,
                0,
                3,
            ),
        )
        // The player no longer has an item (stopped / queue cleared).
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, null, mediaId, null, segmentId, 1, 3,
            ),
        )
        // Index bounds: negative, equal to count, and an empty playlist.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, segmentId, segmentId, -1, 3,
            ),
        )
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, segmentId, segmentId, 3, 3,
            ),
        )
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, segmentId, segmentId, 0, 0,
            ),
        )
        // A blank captured segment id never matches a missing one.
        assertFalse(
            canApplySegmentHotSwap(
                sessionId, sessionId, mediaId, mediaId, null, "", 1, 3,
            ),
        )
    }

    // ------------------------------------------------------------------------ helpers

    private fun manifest(packVersion: Long = 7L): ChapterAudioManifest {
        return ChapterAudioManifest(
            schemaVersion = 1,
            packVersion = packVersion,
            bookUrl = "https://example.com/book/1",
            bookHash = bookHash,
            chapterUrl = "https://example.com/chapter/1",
            chapterIndex = 0,
            chapterTitle = "第一章 风起",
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

    private fun buildZip(manifest: ChapterAudioManifest): ByteArray {
        val entries = ArrayList<Pair<String, ByteArray>>()
        entries.add(
            BreezeChapterPackStore.MANIFEST_FILE_NAME to
                GSON.toJson(manifest).toByteArray(Charsets.UTF_8),
        )
        manifest.segments.forEachIndexed { index, segment ->
            entries.add(segment.audioFile to ByteArray(64) { (index + 1).toByte() })
        }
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
