package io.legado.app.ui.book.read.page

import io.legado.app.data.entities.BookChapter
import io.legado.app.model.resolvePromotedChapterSlot
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScrollBoundaryTransitionTest {

    @Test
    fun `adjacent chapter promoted when the reader slid into it while waiting`() {
        assertEquals(0, resolvePromotedChapterSlot(1, 0, false))
        assertEquals(0, resolvePromotedChapterSlot(-1, 0, false))
    }

    @Test
    fun `chapter slot stays unchanged outside the promoted case`() {
        // 章节索引没有变化，仍按原偏移写入邻章。
        assertEquals(1, resolvePromotedChapterSlot(1, 1, false))
        assertEquals(-1, resolvePromotedChapterSlot(-1, -1, false))
        // 当前章已存在时不能晋升，避免覆盖已加载的当前章。
        assertEquals(1, resolvePromotedChapterSlot(1, 0, true))
        assertEquals(-1, resolvePromotedChapterSlot(-1, 0, true))
        // 非邻章偏移不受影响。
        assertEquals(0, resolvePromotedChapterSlot(0, 0, false))
        assertEquals(2, resolvePromotedChapterSlot(2, 0, false))
    }

    @Test
    fun `scroll near next boundary requests missing next chapter`() {
        val dataSource = FakeDataSource(
            currentChapter = chapter(),
            pageIndex = 4,
            hasNext = true,
        )
        val requested = mutableListOf<Int>()
        val factory = TextPageFactory(dataSource) { requested.add(it) }

        factory.ensureAdjacentLoadedForScroll()

        assertEquals(listOf(1), requested)
    }

    @Test
    fun `scroll on loading page near next boundary requests missing next chapter`() {
        val dataSource = FakeDataSource(
            currentChapter = null,
            pageIndex = 0,
            hasNext = true,
        )
        val requested = mutableListOf<Int>()
        val factory = TextPageFactory(dataSource) { requested.add(it) }

        factory.ensureAdjacentLoadedForScroll()

        assertEquals(listOf(1), requested)
    }

    @Test
    fun `scroll near previous boundary requests missing previous chapter`() {
        val dataSource = FakeDataSource(
            currentChapter = chapter(),
            pageIndex = 1,
            hasPrev = true,
        )
        val requested = mutableListOf<Int>()
        val factory = TextPageFactory(dataSource) { requested.add(it) }

        factory.ensureAdjacentLoadedForScroll()

        assertEquals(listOf(-1), requested)
    }

    @Test
    fun `loaded adjacent chapters are not requested again`() {
        val dataSource = FakeDataSource(
            currentChapter = chapter(),
            nextChapter = chapter(),
            prevChapter = chapter(),
            pageIndex = 0,
            hasNext = true,
            hasPrev = true,
        )
        val requested = mutableListOf<Int>()
        val factory = TextPageFactory(dataSource) { requested.add(it) }

        factory.ensureAdjacentLoadedForScroll()

        assertTrue(requested.isEmpty())
    }

    @Test
    fun `non scroll mode never requests adjacent chapters`() {
        val dataSource = FakeDataSource(
            currentChapter = chapter(),
            pageIndex = 0,
            isScroll = false,
            hasNext = true,
            hasPrev = true,
        )
        val requested = mutableListOf<Int>()
        val factory = TextPageFactory(dataSource) { requested.add(it) }

        factory.ensureAdjacentLoadedForScroll()

        assertTrue(requested.isEmpty())
    }

    @Test
    fun `previous boundary walks multiple pages until a valid page is reached`() {
        var step = resolvePrevChapterScrollBoundary(
            pageOffset = 250,
            movedToPrev = true,
            hasCurrentChapter = true,
            pageHeight = 100,
        )
        assertEquals(150, step.pageOffset)
        assertFalse(step.abortAnim)
        assertFalse(step.stop)

        step = resolvePrevChapterScrollBoundary(
            pageOffset = step.pageOffset,
            movedToPrev = true,
            hasCurrentChapter = true,
            pageHeight = 60,
        )
        assertEquals(90, step.pageOffset)
        assertFalse(step.stop)

        // 短页高度无效时不能继续减，否则会越过页首。
        step = resolvePrevChapterScrollBoundary(
            pageOffset = step.pageOffset,
            movedToPrev = true,
            hasCurrentChapter = true,
            pageHeight = 0,
        )
        assertEquals(0, step.pageOffset)
        assertFalse(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `previous boundary resets offset while previous chapter is loading`() {
        val step = resolvePrevChapterScrollBoundary(
            pageOffset = 90,
            movedToPrev = true,
            hasCurrentChapter = false,
            pageHeight = 100,
        )
        assertEquals(0, step.pageOffset)
        assertTrue(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `previous boundary stops at the first chapter`() {
        val step = resolvePrevChapterScrollBoundary(
            pageOffset = 90,
            movedToPrev = false,
            hasCurrentChapter = true,
            pageHeight = 100,
        )
        assertEquals(0, step.pageOffset)
        assertTrue(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `next boundary keeps advancing across multiple pages`() {
        var step = resolveNextChapterScrollBoundary(
            pageOffset = -250,
            pageHeight = 100,
            movedToNext = true,
            hasCurrentChapter = true,
        )
        assertEquals(-150, step.pageOffset)
        assertFalse(step.stop)

        step = resolveNextChapterScrollBoundary(
            pageOffset = step.pageOffset,
            pageHeight = 60,
            movedToNext = true,
            hasCurrentChapter = true,
        )
        assertEquals(-90, step.pageOffset)
        assertFalse(step.stop)
    }

    @Test
    fun `next boundary clamps a short last page to zero`() {
        val step = resolveNextChapterScrollBoundary(
            pageOffset = -90,
            pageHeight = 0,
            movedToNext = true,
            hasCurrentChapter = true,
        )
        assertEquals(0, step.pageOffset)
        assertFalse(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `next boundary resets offset while next chapter is loading`() {
        val step = resolveNextChapterScrollBoundary(
            pageOffset = -90,
            pageHeight = 100,
            movedToNext = true,
            hasCurrentChapter = false,
        )
        assertEquals(0, step.pageOffset)
        assertTrue(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `next boundary clamps at the last chapter`() {
        val step = resolveNextChapterScrollBoundary(
            pageOffset = -90,
            pageHeight = 100,
            movedToNext = false,
            hasCurrentChapter = true,
        )
        assertEquals(-100, step.pageOffset)
        assertTrue(step.abortAnim)
        assertTrue(step.stop)
    }

    @Test
    fun `scroll loop is bounded and requests preload before crossing`() {
        val scroll = source(
            "app/src/main/java/io/legado/app/ui/book/read/page/ContentTextView.kt"
        ).substringAfter("fun scroll(mOffset: Int)")
            .substringBefore("fun submitRenderTask")

        assertTrue(scroll.contains("pageFactory.ensureAdjacentLoadedForScroll()"))
        assertTrue(scroll.contains("!pageFactory.hasCurrentChapter() && pageOffset < 0"))
        assertTrue(scroll.indexOf("guard++ < 8") > 0)
        assertEquals(2, Regex("guard\\+\\+ < 8").findAll(scroll).count())
    }

    private fun chapter(): TextChapter = TextChapter(
        chapter = BookChapter(title = "chapter"),
        position = 0,
        title = "chapter",
        chaptersSize = 2,
        sameTitleRemoved = false,
        isVip = false,
        isPay = false,
        effectiveReplaceRules = null,
    ).apply { isCompleted = true }

    private class FakeDataSource(
        override val currentChapter: TextChapter? = null,
        override val nextChapter: TextChapter? = null,
        override val prevChapter: TextChapter? = null,
        override val isScroll: Boolean = true,
        override val pageIndex: Int = 0,
        private val hasNext: Boolean = false,
        private val hasPrev: Boolean = false,
    ) : DataSource {

        override fun hasNextChapter(): Boolean = hasNext

        override fun hasPrevChapter(): Boolean = hasPrev

        override fun upContent(relativePosition: Int, resetPageOffset: Boolean) = Unit
    }

    private fun source(relativePath: String): String {
        val userDir = requireNotNull(System.getProperty("user.dir"))
        val root = generateSequence(File(userDir)) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }
        return File(root, relativePath).readText()
    }
}
