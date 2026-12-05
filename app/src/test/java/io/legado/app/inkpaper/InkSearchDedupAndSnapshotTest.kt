package io.legado.app.inkpaper

import io.legado.app.data.entities.SearchBook
import io.legado.app.inkpaper.ui.search.orderUniqueSearchBooks
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkSearchDedupAndSnapshotTest {

    @Test
    fun `dedup keeps strong matches first and reports strong presence`() {
        val strongA = book("https://strong-a.com/1", "诡秘之主", "爱潜水的乌贼")
        val weak = book("https://weak.com/2", "另一个故事", "某作者")
        val strongB = book("https://strong-b.com/3", "诡秘之主动漫", "某作者")
        val duplicateStrongA = book("https://strong-a.com/1", "诡秘之主", "爱潜水的乌贼")
        val duplicateWeak = book("https://weak.com/2", "另一个故事", "某作者")

        val (ordered, hasStrong) = orderUniqueSearchBooks(
            listOf(weak, strongA, duplicateWeak, duplicateStrongA, strongB),
            "诡秘之主",
        )

        assertTrue(hasStrong)
        assertEquals(3, ordered.size)
        assertEquals(
            listOf("https://strong-a.com/1", "https://strong-b.com/3", "https://weak.com/2"),
            ordered.map { it.bookUrl },
        )
    }

    @Test
    fun `no strong match reports false`() {
        val (ordered, hasStrong) = orderUniqueSearchBooks(
            listOf(
                book("https://weak-a.com/1", "另一个故事", "某作者"),
                book("https://weak-b.com/2", "完全无关", "另一作者"),
                book("https://weak-a.com/1", "另一个故事", "某作者"),
            ),
            "诡秘之主",
        )

        assertFalse(hasStrong)
        assertEquals(2, ordered.size)
    }

    @Test
    fun `replacing immutable snapshots while iterating does not throw ConcurrentModificationException`() {
        val holder = SnapshotHolder()
        val snapshots = (0 until 32).map { page ->
            (0..page).map { index -> book("https://example.com/$page/$index") }
        }

        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val failures = ConcurrentLinkedQueue<Throwable>()

        val writer = Thread {
            try {
                start.await()
                repeat(2_000) { round ->
                    holder.books = snapshots[round % snapshots.size]
                }
            } catch (throwable: Throwable) {
                failures.add(throwable)
            } finally {
                done.countDown()
            }
        }
        val reader = Thread {
            try {
                start.await()
                repeat(2_000) {
                    val snapshot = holder.books
                    var totalUrls = 0
                    for (candidate in snapshot) {
                        totalUrls += candidate.bookUrl.length
                    }
                    if (totalUrls < 0) throw AssertionError("unreachable")
                }
            } catch (throwable: Throwable) {
                failures.add(throwable)
            } finally {
                done.countDown()
            }
        }

        writer.start()
        reader.start()
        start.countDown()

        assertTrue("worker threads did not finish in time", done.await(10, TimeUnit.SECONDS))
        assertTrue(
            "concurrent snapshot access failed: ${failures.firstOrNull()}",
            failures.isEmpty(),
        )

        // A snapshot captured before the reference swap remains untouched.
        val captured = holder.books
        holder.books = listOf(book("https://replacement.com/1"))
        var capturedUrls = 0
        for (candidate in captured) {
            capturedUrls += candidate.bookUrl.length
        }
        assertTrue(capturedUrls > 0)
        assertEquals(1, holder.books.size)
    }

    private class SnapshotHolder {
        @Volatile
        var books: List<SearchBook> = emptyList()
    }

    private fun book(bookUrl: String, name: String = "书名", author: String = "作者") =
        SearchBook(bookUrl = bookUrl, name = name, author = author)
}
