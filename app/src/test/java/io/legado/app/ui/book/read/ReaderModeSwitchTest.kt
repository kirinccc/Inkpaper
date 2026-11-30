package io.legado.app.ui.book.read

import io.legado.app.constant.PageAnim
import io.legado.app.inkpaper.ui.reader.InkReaderOverlayState
import io.legado.app.inkpaper.ui.reader.pageAnimToSegmentIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReaderModeSwitchTest {

    @Test
    fun `switching page animation while paragraph mode is enabled exits paragraph mode`() {
        val byPreference = resolvePageAnimChange(
            requestedPageAnim = PageAnim.slidePageAnim,
            paragraphReadMode = true,
            paragraphModeActive = false,
        )
        assertEquals(PageAnim.slidePageAnim, byPreference.pageAnim)
        assertTrue(byPreference.exitParagraphMode)

        val byActiveState = resolvePageAnimChange(
            requestedPageAnim = PageAnim.scrollPageAnim,
            paragraphReadMode = false,
            paragraphModeActive = true,
        )
        assertTrue(byActiveState.exitParagraphMode)

        val normalReading = resolvePageAnimChange(
            requestedPageAnim = PageAnim.coverPageAnim,
            paragraphReadMode = false,
            paragraphModeActive = false,
        )
        assertEquals(PageAnim.coverPageAnim, normalReading.pageAnim)
        assertFalse(normalReading.exitParagraphMode)
    }

    @Test
    fun `page animation action exits paragraph mode before applying the new animation`() {
        val activity = source(READ_BOOK_ACTIVITY)
        val handler = activity.substringAfter("override fun onPageAnimChanged(anim: Int)")
            .substringBefore("override fun onBrightnessChanged")

        assertOrder(
            handler,
            "val change = resolvePageAnimChange(",
            "if (change.exitParagraphMode)",
            "putPrefBoolean(PreferKey.paragraphReadMode, false)",
            "updateParagraphMode()",
            "ReadBook.book?.setPageAnim(-1)",
            "lifecycleScope.launch(IO) { book.update() }",
            "ReadBookConfig.pageAnim = anim",
            "ReadBookConfig.save()",
            "binding.readView.upPageAnim()",
            "ReadBook.loadContent(false)",
            "postEvent(EventBus.UP_CONFIG, arrayListOf(3))",
            "pageAnim = ReadBook.pageAnim()",
            "paragraphMode = paragraphModeActive",
        )

        val syncState = activity.substringAfter("private fun syncInkOverlayState(visible: Boolean)")
            .substringBefore("private fun showInkOverlay()")
        assertTrue(syncState.contains("pageAnim = ReadBook.pageAnim()"))
        assertTrue(syncState.contains("paragraphMode = paragraphModeActive"))
    }

    @Test
    fun `resetting the single book page animation falls back to the global value`() {
        val book = source(BOOK)
        val getPageAnim = book.substringAfter("fun getPageAnim(): Int {")
            .substringBefore("fun setImageStyle")

        assertTrue(getPageAnim.contains("var pageAnim = config.pageAnim"))
        assertTrue(
            getPageAnim.contains(
                "?: if (isImage) PageAnim.scrollPageAnim else ReadBookConfig.pageAnim"
            )
        )
        assertTrue(getPageAnim.contains("if (pageAnim < 0)"))
        assertTrue(getPageAnim.contains("pageAnim = ReadBookConfig.pageAnim"))
        assertTrue(getPageAnim.contains("return pageAnim"))

        val activity = source(READ_BOOK_ACTIVITY)
        val handler = activity.substringAfter("override fun onPageAnimChanged(anim: Int)")
            .substringBefore("override fun onBrightnessChanged")
        assertTrue(handler.contains("ReadBook.book?.setPageAnim(-1)"))
    }

    @Test
    fun `quick settings page animation panel tracks overlay state and hints paragraph mode`() {
        val overlay = source(INK_READER_OVERLAY)
        val quickSettings = overlay.substringAfter("// 翻页")
            .substringBefore("// 排版间距")

        assertTrue(
            overlay.contains("val pageAnim: Int = ReadBookConfig.pageAnim")
        )
        assertTrue(overlay.contains("val paragraphMode: Boolean = false"))
        assertTrue(
            overlay.contains(
                "remember(state.showQuickSettings, state.pageAnim)"
            )
        )
        assertTrue(overlay.contains("pageAnimToSegmentIndex(state.pageAnim)"))
        assertTrue(quickSettings.contains("actions.onPageAnimChanged(anim)"))
        assertTrue(quickSettings.contains("if (state.paragraphMode)"))
        assertTrue(
            quickSettings.contains("当前为段落阅读模式，选择翻页方式将自动退出段落模式")
        )
    }

    @Test
    fun `overlay page animation index mapping stays consistent with overlay state`() {
        val expectedIndex = mapOf(
            PageAnim.simulationPageAnim to 0,
            PageAnim.coverPageAnim to 1,
            PageAnim.slidePageAnim to 2,
            PageAnim.scrollPageAnim to 3,
            PageAnim.noAnim to 0,
        )

        expectedIndex.forEach { (anim, index) ->
            assertEquals(index, pageAnimToSegmentIndex(anim))
            val state = InkReaderOverlayState(pageAnim = anim, paragraphMode = true)
            assertEquals(anim, state.pageAnim)
            assertTrue(state.paragraphMode)
            assertEquals(index, pageAnimToSegmentIndex(state.pageAnim))
        }

        // 快速设置面板下标 -> PageAnim 的反向映射
        val optionToPageAnim = listOf(
            PageAnim.simulationPageAnim,
            PageAnim.coverPageAnim,
            PageAnim.slidePageAnim,
            PageAnim.scrollPageAnim,
        )
        optionToPageAnim.forEachIndexed { index, anim ->
            assertEquals(index, pageAnimToSegmentIndex(anim))
        }
    }

    private fun assertOrder(source: String, vararg expected: String) {
        var position = -1
        expected.forEach { text ->
            val next = source.indexOf(text)
            assertTrue("Missing or out of order: $text", next > position)
            position = next
        }
    }

    private fun source(path: String): String {
        val userDir = requireNotNull(System.getProperty("user.dir"))
        val root = generateSequence(File(userDir)) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }
        return File(root, path).readText().replace("\r\n", "\n")
    }

    private companion object {
        const val READ_BOOK_ACTIVITY =
            "app/src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt"
        const val BOOK = "app/src/main/java/io/legado/app/data/entities/Book.kt"
        const val INK_READER_OVERLAY =
            "app/src/main/java/io/legado/app/inkpaper/ui/reader/InkReaderOverlay.kt"
    }
}
