package io.legado.app.inkpaper.navigation

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Collections

object InkNavCache {

    private const val MAX_CACHE_ENTRIES = 200

    private val searchBooks: MutableMap<String, SearchBook> = Collections.synchronizedMap(
        object : LinkedHashMap<String, SearchBook>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, SearchBook>?,
            ): Boolean = size > MAX_CACHE_ENTRIES
        },
    )

    private val books: MutableMap<String, Book> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Book>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Book>?,
            ): Boolean = size > MAX_CACHE_ENTRIES
        },
    )

    fun putSearchBook(book: SearchBook) {
        searchBooks[book.bookUrl] = book
    }

    fun getSearchBook(bookUrl: String): SearchBook? = searchBooks[bookUrl]

    fun putBook(book: Book) {
        books[book.bookUrl] = book
    }

    fun getBook(bookUrl: String): Book? = books[bookUrl]

    fun encodeKey(raw: String): String =
        if (raw.isEmpty()) {
            ""
        } else {
            Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
        }

    fun decodeKey(encoded: String): String =
        if (encoded.isEmpty()) {
            ""
        } else {
            runCatching {
                String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
            }.getOrDefault(encoded)
        }
}
