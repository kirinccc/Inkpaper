package io.legado.app.inkpaper

import io.legado.app.data.entities.SearchBook
import io.legado.app.inkpaper.ui.discover.mergeExploreBooks
import org.junit.Assert.assertEquals
import org.junit.Test

class InkExploreDedupTest {

    @Test
    fun `reset keeps only first occurrence of each incoming bookUrl`() {
        val existing = listOf(book("https://a.com/1"), book("https://b.com/2"))
        val incoming = listOf(
            book("https://c.com/3", "c"),
            book("https://d.com/4", "d"),
            book("https://c.com/3", "c-duplicate"),
            book("https://c.com/3", "c-duplicate-2"),
        )

        val merged = mergeExploreBooks(existing, incoming, reset = true)

        assertEquals(
            listOf("https://c.com/3", "https://d.com/4"),
            merged.map { it.bookUrl },
        )
        assertEquals("c", merged.first().name)
    }

    @Test
    fun `merge preserves existing order and drops duplicate bookUrls`() {
        val existing = listOf(book("https://a.com/1"), book("https://b.com/2"))
        val incoming = listOf(
            book("https://b.com/2", "b-incoming"),
            book("https://c.com/3", "c"),
            book("https://b.com/2", "b-duplicate"),
        )

        val merged = mergeExploreBooks(existing, incoming, reset = false)

        assertEquals(
            listOf("https://a.com/1", "https://b.com/2", "https://c.com/3"),
            merged.map { it.bookUrl },
        )
        // The existing occurrence wins; the duplicate incoming item is dropped.
        assertEquals("https://b.com/2", merged[1].name)
    }

    private fun book(bookUrl: String, name: String = bookUrl) =
        SearchBook(bookUrl = bookUrl, name = name)
}
