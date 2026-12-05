package io.legado.app.inkpaper

import io.legado.app.inkpaper.design.coverShadeIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkCoverShadeIndexTest {

    @Test
    fun intMinValueHashKeepsIndexInRange() {
        // "polygenelubricants".hashCode() == Int.MIN_VALUE，abs() 后仍为负数，旧实现会越界。
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        val index = coverShadeIndex("polygenelubricants", 6)
        assertTrue("index=$index", index in 0 until 6)
    }

    @Test
    fun edgeTitlesProduceValidIndex() {
        val titles = listOf(
            "",
            "三体",
            "红楼梦",
            "a",
            "polygenelubricants",
            "Lorem ipsum dolor sit amet, consectetur adipiscing elit",
            "长".repeat(500),
        )
        val shadeCounts = listOf(1, 2, 6, 16)
        for (title in titles) {
            for (shadeCount in shadeCounts) {
                val index = coverShadeIndex(title, shadeCount)
                assertTrue(
                    "title=$title shadeCount=$shadeCount index=$index",
                    index in 0 until shadeCount,
                )
            }
        }
    }
}
