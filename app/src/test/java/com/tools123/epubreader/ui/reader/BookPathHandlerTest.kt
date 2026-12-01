package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BookPathHandlerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun layout(): File {
        val books = tmp.newFolder("books")
        val chapter = File(books, "book1/extracted/OEBPS/text/ch1.xhtml")
        chapter.parentFile!!.mkdirs()
        chapter.writeText("<html><body>chapter</body></html>")
        File(books, "book1/extracted/cover.png").writeBytes(byteArrayOf(1, 2, 3))
        File(books, "secret.txt").writeText("outside")
        File(books, "book2/extracted/x.xhtml").apply { parentFile!!.mkdirs() }.writeText("other")
        return books
    }

    @Test
    fun serves_file_inside_active_book() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        val file = handler.resolve("book1/extracted/OEBPS/text/ch1.xhtml")
        assertNotNull(file)
        assertEquals("ch1.xhtml", file!!.name)
        assertNotNull(handler.handle("book1/extracted/OEBPS/text/ch1.xhtml"))
        assertNull(handler.handle("book1/extracted/../secret.txt"))
    }

    @Test
    fun accepts_leading_slash_and_book_prefix_forms() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        assertNotNull(handler.resolve("/book/book1/extracted/cover.png"))
        assertNotNull(handler.resolve("book/book1/extracted/cover.png"))
    }

    @Test
    fun rejects_relative_traversal() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        assertNull(handler.resolve("book1/extracted/../../secret.txt"))
        assertNull(handler.resolve("book1/extracted/OEBPS/text/../../../../../../secret.txt"))
    }

    @Test
    fun rejects_percent_encoded_traversal() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        assertNull(handler.resolve("book1/extracted/%2e%2e%2f%2e%2e%2fsecret.txt"))
        assertNull(handler.resolve("book1/extracted/..%2f..%2fsecret.txt"))
        assertNull(handler.resolve("book1/extracted/%2E%2E%5Csecret.txt"))
    }

    @Test
    fun rejects_absolute_path_and_directory() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        assertNull(handler.resolve("/etc/passwd"))
        assertNull(handler.resolve("C:/Windows/win.ini"))
        assertNull(handler.resolve("book1/extracted/OEBPS"))
        assertNull(handler.resolve("book1/extracted/"))
        assertNull(handler.resolve(""))
    }

    @Test
    fun rejects_other_book_when_active_book_set() {
        val books = layout()
        val handler = BookPathHandler(books) { "book1" }
        assertNull(handler.resolve("book2/extracted/x.xhtml"))
        val switched = BookPathHandler(books) { "book2" }
        assertNotNull(switched.resolve("book2/extracted/x.xhtml"))
        assertNull(switched.resolve("book1/extracted/cover.png"))
    }

    @Test
    fun rejects_blank_active_book_and_missing_file() {
        val books = layout()
        assertNull(BookPathHandler(books) { "" }.resolve("book1/extracted/cover.png"))
        assertNull(BookPathHandler(books) { "book1" }.resolve("book1/extracted/nope.png"))
    }

    @Test
    fun serves_a_pdf_page_picture_drawn_on_the_spot() {
        val books = layout()
        val asked = mutableListOf<Pair<String, Int>>()
        val handler = BookPathHandler(
            books,
            pageImage = { bookId, page -> asked += bookId to page; byteArrayOf(9, 8, 7) },
        ) { "book1" }

        assertNotNull(handler.handle("book1/extracted/pages/page-0007.jpg"))
        assertEquals(listOf("book1" to 7), asked)
    }

    @Test
    fun a_page_the_book_cannot_draw_is_a_miss() {
        val books = layout()
        val handler = BookPathHandler(books, pageImage = { _, _ -> null }) { "book1" }

        assertNull(handler.handle("book1/extracted/pages/page-0007.jpg"))
        assertNull(handler.handle("book1/extracted/pages/not-a-page.jpg"))
    }

    @Test
    fun a_page_picture_still_cannot_leave_the_active_book() {
        val books = layout()
        val asked = mutableListOf<Pair<String, Int>>()
        val handler = BookPathHandler(
            books,
            pageImage = { bookId, page -> asked += bookId to page; byteArrayOf(1) },
        ) { "book1" }

        assertNull(handler.handle("book2/extracted/pages/page-0001.jpg"))
        assertNull(handler.handle("book1/extracted/../../pages/page-0001.jpg"))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun only_book_asset_host_is_allowed() {
        assertTrue(isBookAssetHost("appassets.androidplatform.net"))
        assertTrue(isBookAssetHost("AppAssets.AndroidPlatform.Net"))
        assertFalse(isBookAssetHost("evil.example.com"))
        assertFalse(isBookAssetHost("169.254.169.254"))
        assertFalse(isBookAssetHost(null))
    }
}
