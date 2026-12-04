package io.legado.app.inkpaper.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the Studio book-list protocol and the chapter badge / range
 * selection algorithms. No Android runtime is required.
 */
class BreezeStudioSelectionAndBooksTest {

    // ------------------------------------------------------- parseStudioBooksResponse

    @Test
    fun `parseStudioBooksResponse reads array under books items and data`() {
        val books = parseStudioBooksResponse(
            """{ "books": [ { "bookHash": "hash-books", "bookTitle": "Books" } ] }""",
        )
        assertEquals(1, books.size)
        assertEquals("hash-books", books[0].bookHash)
        assertEquals("Books", books[0].bookTitle)

        val items = parseStudioBooksResponse(
            """{ "items": [ { "bookHash": "hash-items" } ] }""",
        )
        assertEquals(1, items.size)
        assertEquals("hash-items", items[0].bookHash)

        val data = parseStudioBooksResponse(
            """{ "data": [ { "bookHash": "hash-data" } ] }""",
        )
        assertEquals(1, data.size)
        assertEquals("hash-data", data[0].bookHash)
    }

    @Test
    fun `parseStudioBooksResponse reads top level array`() {
        val books = parseStudioBooksResponse(
            """[ { "bookHash": "a" }, { "bookHash": "b" } ]""",
        )
        assertEquals(2, books.size)
        assertEquals(listOf("a", "b"), books.map { it.bookHash })
    }

    @Test
    fun `parseStudioBooksResponse returns empty list for blank invalid or non array json`() {
        assertTrue(parseStudioBooksResponse("").isEmpty())
        assertTrue(parseStudioBooksResponse("   ").isEmpty())
        assertTrue(parseStudioBooksResponse("not-json").isEmpty())
        assertTrue(parseStudioBooksResponse("{}").isEmpty())
        assertTrue(parseStudioBooksResponse("""{ "books": "nope" }""").isEmpty())
        assertTrue(parseStudioBooksResponse("42").isEmpty())
        assertTrue(parseStudioBooksResponse("null").isEmpty())
    }

    @Test
    fun `parseStudioBooksResponse filters blank book hash`() {
        val books = parseStudioBooksResponse(
            """[ { "bookHash": "  ", "bookTitle": "blank" }, { "bookTitle": "missing" }, { "bookHash": "kept" } ]""",
        )
        assertEquals(1, books.size)
        assertEquals("kept", books[0].bookHash)
    }

    @Test
    fun `parseStudioBooksResponse falls back to zero for missing and null numerics`() {
        val fromNulls = parseStudioBooksResponse(
            """
            [ { "bookHash": "h",
                "total": null, "ready": null, "pending": null, "failed": null,
                "warnCount": null, "updatedAt": null, "diskBytes": null } ]
            """.trimIndent(),
        ).single()
        assertEquals(0, fromNulls.total)
        assertEquals(0, fromNulls.ready)
        assertEquals(0, fromNulls.pending)
        assertEquals(0, fromNulls.failed)
        assertEquals(0, fromNulls.warnCount)
        assertEquals(0.0, fromNulls.updatedAt, 0.0)
        assertEquals(0L, fromNulls.diskBytes)

        val fromMissing = parseStudioBooksResponse("""[ { "bookHash": "h" } ]""").single()
        assertEquals(0, fromMissing.total)
        assertEquals(0, fromMissing.ready)
        assertEquals(0, fromMissing.pending)
        assertEquals(0, fromMissing.failed)
        assertEquals(0, fromMissing.warnCount)
        assertEquals(0.0, fromMissing.updatedAt, 0.0)
        assertEquals(0L, fromMissing.diskBytes)
    }

    @Test
    fun `parseStudioBooksResponse parses long diskBytes and double updatedAt`() {
        val book = parseStudioBooksResponse(
            """[ { "bookHash": "h", "diskBytes": 8589934592, "updatedAt": 1712345678.75 } ]""",
        ).single()
        assertEquals(8589934592L, book.diskBytes)
        assertEquals(1712345678.75, book.updatedAt, 0.0)
    }

    @Test
    fun `parseStudioBooksResponse supports snake case fields`() {
        val book = parseStudioBooksResponse(
            """
            { "items": [ {
                "book_hash": "h", "book_url": "u", "book_title": "t",
                "total": 10, "ready": 4, "pending": 3, "failed": 2,
                "warn_count": 1, "updated_at": 12.5, "disk_bytes": 4096
            } ] }
            """.trimIndent(),
        ).single()
        assertEquals("h", book.bookHash)
        assertEquals("u", book.bookUrl)
        assertEquals("t", book.bookTitle)
        assertEquals(10, book.total)
        assertEquals(4, book.ready)
        assertEquals(3, book.pending)
        assertEquals(2, book.failed)
        assertEquals(1, book.warnCount)
        assertEquals(12.5, book.updatedAt, 0.0)
        assertEquals(4096L, book.diskBytes)
    }

    // ----------------------------------------------------------- resolveChapterBadges

    @Test
    fun `resolveChapterBadges applies full badge priority order`() {
        val badges = resolveChapterBadges(
            chapterIndices = listOf(0, 1, 2, 3, 4),
            localCachedChapterIndices = setOf(0),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 0, status = "ready"),
                StudioChapterStatus(chapterIndex = 1, status = "ready"),
                StudioChapterStatus(chapterIndex = 2, status = "pending"),
                StudioChapterStatus(chapterIndex = 3, status = "failed"),
            ),
        )
        assertEquals(ChapterSyncBadge.LOCAL_CACHED, badges[0])
        assertEquals(ChapterSyncBadge.PC_READY, badges[1])
        assertEquals(ChapterSyncBadge.PC_SYNTHESIZING, badges[2])
        assertEquals(ChapterSyncBadge.PC_FAILED, badges[3])
        assertEquals(ChapterSyncBadge.NONE, badges[4])
    }

    @Test
    fun `resolveChapterBadges keeps highest remote priority for duplicate indexes`() {
        val readyWins = resolveChapterBadges(
            chapterIndices = listOf(3),
            localCachedChapterIndices = emptySet(),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 3, status = "failed"),
                StudioChapterStatus(chapterIndex = 3, status = "pending"),
                StudioChapterStatus(chapterIndex = 3, status = "ready"),
            ),
        )
        assertEquals(ChapterSyncBadge.PC_READY, readyWins[3])

        val synthesizingWins = resolveChapterBadges(
            chapterIndices = listOf(4),
            localCachedChapterIndices = emptySet(),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 4, status = "failed"),
                StudioChapterStatus(chapterIndex = 4, status = "queued"),
            ),
        )
        assertEquals(ChapterSyncBadge.PC_SYNTHESIZING, synthesizingWins[4])

        val failedAlone = resolveChapterBadges(
            chapterIndices = listOf(5),
            localCachedChapterIndices = emptySet(),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 5, status = "failed"),
            ),
        )
        assertEquals(ChapterSyncBadge.PC_FAILED, failedAlone[5])
    }

    @Test
    fun `resolveChapterBadges tolerates case and whitespace in remote statuses`() {
        assertTrue(isRemoteStatusSynthesizing(" Pending "))
        assertTrue(isRemoteStatusSynthesizing("DIRECTING"))
        assertTrue(isRemoteStatusSynthesizing("Synthesizing "))
        assertTrue(isRemoteStatusSynthesizing(" queued"))
        assertTrue(isRemoteStatusSynthesizing("RUNNING"))
        assertTrue(isRemoteStatusReady(" Ready "))
        assertTrue(isRemoteStatusFailed("FAILED"))

        val badges = resolveChapterBadges(
            chapterIndices = listOf(1, 2, 3, 4),
            localCachedChapterIndices = emptySet(),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 1, status = " READY "),
                StudioChapterStatus(chapterIndex = 2, status = "\tQueued\n"),
                StudioChapterStatus(chapterIndex = 3, status = "Failed"),
            ),
        )
        assertEquals(ChapterSyncBadge.PC_READY, badges[1])
        assertEquals(ChapterSyncBadge.PC_SYNTHESIZING, badges[2])
        assertEquals(ChapterSyncBadge.PC_FAILED, badges[3])
        assertEquals(ChapterSyncBadge.NONE, badges[4])
    }

    @Test
    fun `resolveChapterBadges ignores unknown and blank remote statuses`() {
        assertFalse(isRemoteStatusSynthesizing("unknown"))
        assertFalse(isRemoteStatusReady(""))
        assertFalse(isRemoteStatusFailed("done"))

        val badges = resolveChapterBadges(
            chapterIndices = listOf(7, 8),
            localCachedChapterIndices = emptySet(),
            remoteStatuses = listOf(
                StudioChapterStatus(chapterIndex = 7, status = "mystery"),
                StudioChapterStatus(chapterIndex = 8, status = "  "),
            ),
        )
        assertEquals(ChapterSyncBadge.NONE, badges[7])
        assertEquals(ChapterSyncBadge.NONE, badges[8])
    }

    @Test
    fun `isAlreadyHandledForPush covers badges`() {
        assertTrue(ChapterSyncBadge.LOCAL_CACHED.isAlreadyHandledForPush())
        assertTrue(ChapterSyncBadge.PC_READY.isAlreadyHandledForPush())
        assertTrue(ChapterSyncBadge.PC_SYNTHESIZING.isAlreadyHandledForPush())
        assertFalse(ChapterSyncBadge.PC_FAILED.isAlreadyHandledForPush())
        assertFalse(ChapterSyncBadge.NONE.isAlreadyHandledForPush())
    }

    // ----------------------------------------------- selectChapterRangeByDisplayOrder

    /** Normal (non-volume) ordinals: 1 -> 0, 2 -> 1, 3 -> 3, 4 -> 4, 5 -> 5. */
    private val displayChapters = listOf(
        SelectableChapterRef(chapterIndex = 0, isVolume = false),
        SelectableChapterRef(chapterIndex = 1, isVolume = false),
        SelectableChapterRef(chapterIndex = 2, isVolume = true),
        SelectableChapterRef(chapterIndex = 3, isVolume = false),
        SelectableChapterRef(chapterIndex = 4, isVolume = false),
        SelectableChapterRef(chapterIndex = 5, isVolume = false),
    )

    @Test
    fun `selectChapterRangeByDisplayOrder handles forward and reversed bounds`() {
        val forward = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = 2,
            endOrdinal = 4,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(setOf(1, 3, 4), forward)

        val reversed = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = 4,
            endOrdinal = 2,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(forward, reversed)
    }

    @Test
    fun `selectChapterRangeByDisplayOrder clamps out of bounds ordinals`() {
        val clamped = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = -3,
            endOrdinal = 99,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(setOf(0, 1, 3, 4, 5), clamped)
    }

    @Test
    fun `selectChapterRangeByDisplayOrder skips volumes and handles empty list`() {
        val selection = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = 1,
            endOrdinal = 5,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertFalse(selection.contains(2))
        assertEquals(setOf(0, 1, 3, 4, 5), selection)

        assertTrue(
            selectChapterRangeByDisplayOrder(
                chapters = emptyList(),
                startOrdinal = 1,
                endOrdinal = 3,
                skipHandled = true,
                badges = emptyMap(),
            ).isEmpty(),
        )
    }

    @Test
    fun `selectChapterRangeByDisplayOrder skips handled chapters when requested`() {
        val badges = mapOf(
            0 to ChapterSyncBadge.LOCAL_CACHED,
            1 to ChapterSyncBadge.PC_READY,
            3 to ChapterSyncBadge.PC_SYNTHESIZING,
            4 to ChapterSyncBadge.PC_FAILED,
            5 to ChapterSyncBadge.NONE,
        )
        val skipped = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = 1,
            endOrdinal = 5,
            skipHandled = true,
            badges = badges,
        )
        assertEquals(setOf(4, 5), skipped)

        val notSkipped = selectChapterRangeByDisplayOrder(
            chapters = displayChapters,
            startOrdinal = 1,
            endOrdinal = 5,
            skipHandled = false,
            badges = badges,
        )
        assertEquals(setOf(0, 1, 3, 4, 5), notSkipped)
    }

    // --------------------------------------------------- selectChapterRangeByIndex

    @Test
    fun `selectChapterRangeByIndex handles forward and reversed anchors`() {
        val forward = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 1,
            anchorEndIndex = 3,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(setOf(1, 3), forward)

        val reversed = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 3,
            anchorEndIndex = 1,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(forward, reversed)
    }

    @Test
    fun `selectChapterRangeByIndex skips volumes and supports single chapter`() {
        val single = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 4,
            anchorEndIndex = 4,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertEquals(setOf(4), single)

        val volumeOnly = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 2,
            anchorEndIndex = 2,
            skipHandled = false,
            badges = emptyMap(),
        )
        assertTrue(volumeOnly.isEmpty())
    }

    @Test
    fun `selectChapterRangeByIndex respects skip handled`() {
        val badges = mapOf(
            0 to ChapterSyncBadge.PC_READY,
            1 to ChapterSyncBadge.LOCAL_CACHED,
            3 to ChapterSyncBadge.PC_SYNTHESIZING,
            4 to ChapterSyncBadge.PC_FAILED,
            5 to ChapterSyncBadge.NONE,
        )
        val skipped = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 0,
            anchorEndIndex = 5,
            skipHandled = true,
            badges = badges,
        )
        assertEquals(setOf(4, 5), skipped)

        val notSkipped = selectChapterRangeByIndex(
            chapters = displayChapters,
            anchorStartIndex = 0,
            anchorEndIndex = 5,
            skipHandled = false,
            badges = badges,
        )
        assertEquals(setOf(0, 1, 3, 4, 5), notSkipped)
    }
}
