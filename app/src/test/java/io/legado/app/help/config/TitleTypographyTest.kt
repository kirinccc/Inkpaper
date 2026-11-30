package io.legado.app.help.config

import io.legado.app.ui.book.read.page.provider.resolveTitleTextSizeSp
import org.junit.Assert.assertEquals
import org.junit.Test

class TitleTypographyTest {

    @Test
    fun `legacy configs without title typography version are migrated`() {
        val zero = ReadBookConfig.Config(titleTypographyVersion = 0, titleSize = 0)
        val four = ReadBookConfig.Config(titleTypographyVersion = 0, titleSize = 4)

        normalizeTitleTypographyConfigs(listOf(zero, four))

        assertEquals(DEFAULT_TITLE_SIZE_DELTA, zero.titleSize)
        assertEquals(DEFAULT_TITLE_SIZE_DELTA, four.titleSize)
        assertEquals(1, zero.titleTypographyVersion)
        assertEquals(1, four.titleTypographyVersion)
    }

    @Test
    fun `migrated configs keep user adjusted title size`() {
        val zero = ReadBookConfig.Config(titleTypographyVersion = 1, titleSize = 0)
        val two = ReadBookConfig.Config(titleTypographyVersion = 1, titleSize = 2)

        normalizeTitleTypographyConfigs(listOf(zero, two))

        assertEquals(0, zero.titleSize)
        assertEquals(2, two.titleSize)
        assertEquals(1, zero.titleTypographyVersion)
        assertEquals(1, two.titleTypographyVersion)
    }

    @Test
    fun `title text size adds offset and never drops below one sp`() {
        assertEquals(26f, resolveTitleTextSizeSp(20, 6), 0.001f)
        assertEquals(20f, resolveTitleTextSizeSp(20, 0), 0.001f)
        assertEquals(1f, resolveTitleTextSizeSp(0, 0), 0.001f)
        assertEquals(1f, resolveTitleTextSizeSp(-10, 0), 0.001f)
    }
}
