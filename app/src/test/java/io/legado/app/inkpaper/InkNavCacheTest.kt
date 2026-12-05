package io.legado.app.inkpaper

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.inkpaper.navigation.InkNavCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class InkNavCacheTest {

    @Test
    fun `encodeKey and decodeKey round trip special urls without loss`() {
        val urls = listOf(
            "https://example.com/search?q=%E4%B8%89%E4%BD%93+三体&x=1#frag",
            "https://example.com/a+b?x=1&y=2#frag",
            "https://example.com/书 名?kw=三体#片段",
            "https://example.com/already%2Bencoded?q=a+b",
            "http://example.com/plain",
        )

        urls.forEach { raw ->
            val encoded = InkNavCache.encodeKey(raw)
            assertEquals(raw, InkNavCache.decodeKey(encoded))
            // URL-safe alphabet must not need extra escaping inside a navigation route.
            assertEquals(-1, encoded.indexOf('%'))
            assertEquals(-1, encoded.indexOf('+'))
            assertEquals(-1, encoded.indexOf('/'))
            assertEquals(-1, encoded.indexOf('='))
        }

        val special = "https://example.com/search?q=%E4%B8%89%E4%BD%93+三体&x=1#frag"
        assertEquals(special, InkNavCache.decodeKey(InkNavCache.encodeKey(special)))
        assertEquals(
            special,
            String(
                Base64.getUrlDecoder().decode(InkNavCache.encodeKey(special)),
                StandardCharsets.UTF_8,
            ),
        )
    }

    @Test
    fun `empty and invalid keys are handled safely`() {
        assertEquals("", InkNavCache.encodeKey(""))
        assertEquals("", InkNavCache.decodeKey(""))
        assertEquals("%%%not-base64%%%", InkNavCache.decodeKey("%%%not-base64%%%"))
    }

    @Test
    fun `search book cache keeps at most 200 entries and evicts least recently used`() {
        val prefix = "lru-search-"
        for (index in 0 until 205) {
            InkNavCache.putSearchBook(
                SearchBook(bookUrl = "$prefix$index", name = "search-$index"),
            )
        }

        for (index in 0 until 5) {
            assertNull(InkNavCache.getSearchBook("$prefix$index"))
        }
        assertNotNull(InkNavCache.getSearchBook("${prefix}5"))
        assertEquals("search-5", InkNavCache.getSearchBook("${prefix}5")?.name)

        // Touching entry 5 makes entry 6 the least recently used one.
        InkNavCache.putSearchBook(SearchBook(bookUrl = "${prefix}205", name = "search-205"))

        assertNotNull(InkNavCache.getSearchBook("${prefix}5"))
        assertNull(InkNavCache.getSearchBook("${prefix}6"))
        assertNotNull(InkNavCache.getSearchBook("${prefix}204"))
        assertNotNull(InkNavCache.getSearchBook("${prefix}205"))
    }

    @Test
    fun `book cache keeps at most 200 entries and evicts least recently used`() {
        val prefix = "lru-book-"
        for (index in 0 until 205) {
            InkNavCache.putBook(Book(bookUrl = "$prefix$index", name = "book-$index"))
        }

        for (index in 0 until 5) {
            assertNull(InkNavCache.getBook("$prefix$index"))
        }
        assertNotNull(InkNavCache.getBook("${prefix}5"))
        assertEquals("book-5", InkNavCache.getBook("${prefix}5")?.name)

        // Touching entry 5 makes entry 6 the least recently used one.
        InkNavCache.putBook(Book(bookUrl = "${prefix}205", name = "book-205"))

        assertNotNull(InkNavCache.getBook("${prefix}5"))
        assertNull(InkNavCache.getBook("${prefix}6"))
        assertNotNull(InkNavCache.getBook("${prefix}204"))
        assertNotNull(InkNavCache.getBook("${prefix}205"))
    }
}
