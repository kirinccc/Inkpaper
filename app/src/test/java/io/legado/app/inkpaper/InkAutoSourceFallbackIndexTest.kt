package io.legado.app.inkpaper

import io.legado.app.data.entities.BookChapter
import io.legado.app.inkpaper.source.resolveRecoveredProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class InkAutoSourceFallbackIndexTest {

    private fun chapter(index: Int, title: String) = BookChapter(index = index, title = title)

    @Test
    fun `title match uses new source index and keeps original reading position`() {
        val toc = (0..9).map { index ->
            if (index == 7) chapter(index, "第五章·初遇") else chapter(index, "其他章节$index")
        }
        val currentChapter = chapter(5, "第五章 初遇")

        val progress = resolveRecoveredProgress(
            toc = toc,
            currentChapter = currentChapter,
            fallbackIndex = 5,
            fallbackTitle = "第五章 初遇",
            fallbackPos = 1234,
        )

        assertEquals(7, progress.durChapterIndex)
        assertEquals("第五章·初遇", progress.durChapterTitle)
        assertEquals(1234, progress.durChapterPos)
    }

    @Test
    fun `prefetch triggered switch still matches the current reading chapter`() {
        val toc = (0..9).map { index ->
            when (index) {
                7 -> chapter(index, "第五章·初遇")
                8 -> chapter(index, "第八章 夜行")
                else -> chapter(index, "其他章节$index")
            }
        }
        val currentChapter = chapter(5, "第五章 初遇")

        val progress = resolveRecoveredProgress(
            toc = toc,
            currentChapter = currentChapter,
            fallbackIndex = 5,
            fallbackTitle = "第五章 初遇",
            fallbackPos = 777,
        )

        assertEquals(7, progress.durChapterIndex)
        assertEquals("第五章·初遇", progress.durChapterTitle)
        assertEquals(777, progress.durChapterPos)
    }

    @Test
    fun `missing title falls back to clamped index without position`() {
        val toc = listOf(
            chapter(0, "第一章 开端"),
            chapter(1, "第二章 风起"),
            chapter(2, "第三章 云涌"),
            chapter(3, "第四章 落定"),
        )
        val currentChapter = chapter(5, "第五章 初遇")

        val progress = resolveRecoveredProgress(
            toc = toc,
            currentChapter = currentChapter,
            fallbackIndex = 99,
            fallbackTitle = "第五章 初遇",
            fallbackPos = 500,
        )

        assertEquals(3, progress.durChapterIndex)
        assertEquals("第四章 落定", progress.durChapterTitle)
        assertEquals(0, progress.durChapterPos)
    }
}
