package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollChapterSpacingTest {

    @Test
    fun `chapter end padding uses scroll padding in scroll mode`() {
        assertEquals(56, resolveChapterEndPaddingPx(true, 20, 56))
    }

    @Test
    fun `chapter end padding keeps default padding outside scroll mode`() {
        assertEquals(20, resolveChapterEndPaddingPx(false, 20, 56))
    }

    @Test
    fun `scroll title spacing applies natural default when not configured`() {
        assertEquals(16, resolveScrollTitleSpacingPx(true, 0, 16))
        assertEquals(8, resolveScrollTitleSpacingPx(true, 0, 8))
    }

    @Test
    fun `scroll title spacing respects user configured value`() {
        assertEquals(24, resolveScrollTitleSpacingPx(true, 24, 16))
        assertEquals(3, resolveScrollTitleSpacingPx(true, 3, 16))
    }

    @Test
    fun `title spacing is zero outside scroll mode when not configured`() {
        assertEquals(0, resolveScrollTitleSpacingPx(false, 0, 16))
        assertEquals(0, resolveScrollTitleSpacingPx(false, 0, 8))
    }

    @Test
    fun `title spacing outside scroll mode respects user configured value`() {
        assertEquals(12, resolveScrollTitleSpacingPx(false, 12, 16))
    }
}
