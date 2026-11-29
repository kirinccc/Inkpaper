package io.legado.app.inkpaper.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class BreezeContentDigestTest {

    @Test
    fun `normalize paragraphs strips ideographic indent and indent marker`() {
        val normalized = BreezeContentDigest.normalizeParagraphs(
            listOf(
                "\u3000\u3000第一段。",
                "[袮꧁]第二段。",
                "袮第三段。",
                "\u3000\u3000",
                "",
                "  第四段  ",
            ),
        )
        assertEquals(listOf("第一段。", "第二段。", "第三段。", "第四段"), normalized)
        assertEquals(2, BreezeContentDigest.leadingTrimLength("\u3000\u3000第一段。"))
        assertEquals(0, BreezeContentDigest.leadingTrimLength("第一段。"))
        assertEquals(32, BreezeContentDigest.bookHash("https://example.com/book/1").length)
    }

    @Test
    fun `compute content digest is identical regardless of indent and inline title`() {
        val title = "第一章 风起"
        val body = listOf("山雨欲来。", "风满楼。")
        val withFullWidthIndent = listOf("\u3000\u3000山雨欲来。", "\u3000风满楼。")
        val withInlineTitle = listOf(title, "\u3000\u3000山雨欲来。", "风满楼。")

        val plain = BreezeContentDigest.computeContentDigest(body, title)
        val indented = BreezeContentDigest.computeContentDigest(withFullWidthIndent, title)
        val titled = BreezeContentDigest.computeContentDigest(withInlineTitle, title)

        assertFalse(plain.includesTitle)
        assertTrue(titled.includesTitle)
        assertEquals(plain.contentDigest, indented.contentDigest)
        assertEquals(plain.contentDigest, titled.contentDigest)
        assertEquals(16, plain.contentDigest.length)
        assertTrue(plain.contentDigest.matches(Regex("^[0-9a-f]{16}$")))

        val expected = MessageDigest.getInstance("SHA-256")
            .digest("山雨欲来。\n风满楼。".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
        assertEquals(expected, plain.contentDigest)
        assertEquals(2, plain.normalizedParagraphs.size)
        assertEquals(3, titled.normalizedParagraphs.size)
    }

    @Test
    fun `resolve start segment index handles title announcement mid chapter and mid paragraph`() {
        val segments = listOf(
            segment(paragraphIndex = -1, charOffset = 0, charLength = 5),
            segment(paragraphIndex = 0, charOffset = 0, charLength = 4),
            segment(paragraphIndex = 0, charOffset = 4, charLength = 6),
            segment(paragraphIndex = 1, charOffset = 0, charLength = 8),
        )

        // Start of chapter includes the paragraphIndex == -1 title announcement.
        assertEquals(
            0,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 0, 0),
        )
        // A positive trim offset inside paragraph 0 skips the announcement.
        assertEquals(
            1,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 0, 3),
        )
        assertEquals(
            2,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 0, 4),
        )
        // Mid-paragraph offset picks the first segment that still covers it.
        assertEquals(
            2,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 0, 5),
        )
        // Mid-chapter start jumps straight to the requested paragraph.
        assertEquals(
            3,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 1, 0),
        )
        // Requested paragraph is not covered by the pack.
        assertEquals(
            -1,
            BreezeContentDigest.resolveStartSegmentIndex(segments, 2, 0),
        )
        assertEquals(
            -1,
            BreezeContentDigest.resolveStartSegmentIndex(emptyList(), 1, 0),
        )
    }

    @Test
    fun `map logical to runtime paragraph indices keeps identity mapping`() {
        val paragraphs = listOf("第一段。", "第二段。", "第三段。")

        val mapping = BreezeContentDigest.mapLogicalToRuntimeParagraphIndices(
            logicalParagraphs = paragraphs,
            runtimeParagraphs = paragraphs,
        )

        assertArrayEquals(intArrayOf(0, 1, 2), mapping)
        assertEquals(0, BreezeContentDigest.findLogicalIndexForRuntimeParagraph(mapping, 0))
        assertEquals(1, BreezeContentDigest.findLogicalIndexForRuntimeParagraph(mapping, 1))
        assertEquals(2, BreezeContentDigest.findLogicalIndexForRuntimeParagraph(mapping, 2))
    }

    @Test
    fun `map logical to runtime paragraph indices skips title and divider in paragraph mode`() {
        val logical = listOf("第1章", "正文A", "------", "正文B")
        val runtime = listOf("正文A", "正文B")

        val mapping = BreezeContentDigest.mapLogicalToRuntimeParagraphIndices(
            logicalParagraphs = logical,
            runtimeParagraphs = runtime,
        )

        assertArrayEquals(intArrayOf(-1, 0, -1, 1), mapping)
        // Runtime paragraph 1 ("正文B") lives at logical index 3 in the pack.
        assertEquals(3, BreezeContentDigest.findLogicalIndexForRuntimeParagraph(mapping, 1))
        // Start of chapter keeps logical index 0 so the title announcement still plays.
        assertEquals(0, BreezeContentDigest.findLogicalIndexForRuntimeParagraph(mapping, 0))
    }

    private fun segment(
        paragraphIndex: Int,
        charOffset: Int,
        charLength: Int,
    ): ChapterPackSegment {
        return ChapterPackSegment(
            segmentId = "seg_${paragraphIndex}_$charOffset",
            paragraphIndex = paragraphIndex,
            segmentIndex = 0,
            charOffsetInParagraph = charOffset,
            charLength = charLength,
            audioFile = "seg_${paragraphIndex}_$charOffset.opus",
        )
    }
}
