package io.legado.app.model

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReadBookScrollChapterPromotionTest {

    @Test
    fun `next chapter promoted during layout refreshes the current page`() {
        val readBook = source("app/src/main/java/io/legado/app/model/ReadBook.kt")
        val loaders = listOf(
            readBook.substringAfter("fun contentLoadFinish(")
                .substringBefore("suspend fun contentLoadFinishAwait("),
            readBook.substringAfter("suspend fun contentLoadFinishAwait(")
                .substringBefore("private suspend fun publishTextChapterReady("),
        )

        loaders.forEach { loader ->
            val nextChapterBranch = loader.substringAfter("\n                1 -> ")
            assertTrue(nextChapterBranch.contains("curTextChapter === textChapter"))
            assertTrue(nextChapterBranch.contains("layoutCurrentChapterPage("))
            assertTrue(nextChapterBranch.contains("finishCurrentChapterLayout("))
            assertTrue(nextChapterBranch.contains("offset = 0"))
            assertTrue(nextChapterBranch.contains("resetPageOffset = restoredAnchor || (!available && shouldResetPageOffset)"))
            assertOrder(
                nextChapterBranch,
                "for (page in textChapter.layoutChannel)",
                "if (curTextChapter === textChapter)",
                "if (page.index > 1)",
            )
        }

        val pageHandler = readBook.substringAfter("private suspend fun layoutCurrentChapterPage(")
            .substringBefore("private suspend fun finishCurrentChapterLayout(")
        assertTrue(pageHandler.contains("callBack?.upContent("))
        assertTrue(pageHandler.contains("callBack?.onLayoutPageCompleted(index, page)"))

        val finishHandler = readBook.substringAfter("private suspend fun finishCurrentChapterLayout(")
            .substringBefore("private suspend fun publishTextChapterReady(")
        assertTrue(finishHandler.contains("callBack?.upContent("))
        assertTrue(finishHandler.contains("curPageChanged("))
        assertTrue(finishHandler.contains("callBack?.contentLoadFinish()"))
    }

    @Test
    fun `failed content load releases the loading lock`() {
        val readBook = source("app/src/main/java/io/legado/app/model/ReadBook.kt")
        val loadContent = readBook.substringAfter("fun loadContent(\n        index: Int")
            .substringBefore("suspend fun loadContentAwait(")

        assertTrue(loadContent.contains("if (addLoading(index))"))
        val errorHandler = loadContent.substringAfter(".onError {")
            .substringBefore("AppLog.put(")
        assertTrue(errorHandler.contains("removeLoading(index)"))
    }

    @Test
    fun `page animation change resets the book override and reloads layout`() {
        val activity = source("app/src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt")
        val onPageAnimChanged = activity
            .substringAfter("override fun onPageAnimChanged(anim: Int)")
            .substringBefore("override fun onBrightnessChanged")

        assertOrder(
            onPageAnimChanged,
            "ReadBook.book?.setPageAnim(-1)",
            "ReadBookConfig.pageAnim = anim",
            "ReadBookConfig.save()",
            "binding.readView.upPageAnim()",
            "ReadBook.loadContent(false)",
        )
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
}
