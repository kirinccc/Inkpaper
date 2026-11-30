package io.legado.app.ui.book.read.page

import io.legado.app.data.entities.BookChapter
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.delegate.resolveNextPageOffset
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScrollChapterAdvanceTest {

    @Test
    fun `scroll mode advances from the last page without a preloaded next chapter`() {
        val dataSource = FakeDataSource(
            currentChapter = completedChapter(),
            nextChapter = null,
            hasNext = true,
        )
        var moveCount = 0
        var movedWantedContent: Boolean? = null
        val factory = TextPageFactory(
            dataSource,
            { wantedContent ->
                moveCount++
                movedWantedContent = wantedContent
            },
            { index -> error("unexpected page index move: $index") },
        )

        assertTrue(factory.hasCurrentChapter())
        assertTrue(factory.moveToNext(upContent = true))

        assertEquals(1, moveCount)
        assertEquals(true, movedWantedContent)
        assertEquals(listOf(false), dataSource.upContentCalls)
    }

    @Test
    fun `loading placeholder cannot skip to another chapter`() {
        val dataSource = FakeDataSource(
            currentChapter = null,
            nextChapter = null,
            hasNext = true,
        )
        var moveCount = 0
        val factory = TextPageFactory(
            dataSource,
            { moveCount++ },
            { index -> error("unexpected page index move: $index") },
        )

        assertFalse(factory.hasCurrentChapter())
        assertFalse(factory.moveToNext(upContent = true))

        assertEquals(0, moveCount)
        assertTrue(dataSource.upContentCalls.isEmpty())
    }

    @Test
    fun `click paging never collapses to a zero offset at the chapter end`() {
        val paddingTop = 100
        val visibleHeight = 1000

        assertEquals(-300, resolveNextPageOffset(400f, 420f, paddingTop, visibleHeight))
        assertEquals(-20, resolveNextPageOffset(100f, 120f, paddingTop, visibleHeight))
        assertEquals(
            -visibleHeight,
            resolveNextPageOffset(100f, 100f, paddingTop, visibleHeight)
        )
    }

    @Test
    fun `scroll view pins an unloaded chapter placeholder to the top`() {
        val contentView = source(
            "app/src/main/java/io/legado/app/ui/book/read/page/ContentTextView.kt"
        )
        val scroll = contentView.substringAfter("fun scroll(mOffset: Int)")
            .substringBefore("fun submitRenderTask")
        assertTrue(scroll.contains("!pageFactory.hasCurrentChapter() && pageOffset < 0"))
        assertTrue(scroll.contains("pageFactory.hasCurrentChapter()"))

        val delegate = source(
            "app/src/main/java/io/legado/app/ui/book/read/page/delegate/ScrollPageDelegate.kt"
        )
        val prevPageOffset = delegate.substringAfter("private fun calcPrevPageOffset()")
            .substringBefore("internal fun resolveNextPageOffset")
        assertTrue(prevPageOffset.contains("if (visiblePage.lines.isEmpty())"))
    }

    private fun completedChapter(): TextChapter = TextChapter(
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
        override val currentChapter: TextChapter?,
        override val nextChapter: TextChapter?,
        private val hasNext: Boolean,
        override val isScroll: Boolean = true,
        override val pageIndex: Int = 0,
    ) : DataSource {

        override val prevChapter: TextChapter? = null
        val upContentCalls = mutableListOf<Boolean>()

        override fun hasNextChapter(): Boolean = hasNext

        override fun hasPrevChapter(): Boolean = false

        override fun upContent(relativePosition: Int, resetPageOffset: Boolean) {
            upContentCalls += resetPageOffset
        }
    }

    private fun source(relativePath: String): String {
        val userDir = requireNotNull(System.getProperty("user.dir"))
        val root = generateSequence(File(userDir)) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }
        return File(root, relativePath).readText()
    }
}
