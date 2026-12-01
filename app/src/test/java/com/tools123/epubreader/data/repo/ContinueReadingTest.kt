package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.BookEntity
import org.junit.Assert.*
import org.junit.Test

class ContinueReadingTest {
    @Test fun web_resume_keeps_full_address_and_uses_host_without_title() {
        val url = "https://example.org/book/chapter?lang=zh&page=3#paragraph"
        assertEquals(WebReadingTarget(url, "Chapter 3"), WebReadingTarget.from(url, " Chapter 3 "))
        assertEquals("example.org", WebReadingTarget.from(url, "")?.title)
        listOf("about:blank", "javascript:alert(1)", "file:///tmp/book", "https://", "not a url").forEach {
            assertNull(WebReadingTarget.from(it, "Invalid"))
        }
    }
    private fun book(id: String, format: String, opened: Long = 20) =
        BookEntity(id, id, null, null, null, "/$id", 1, 10, opened, format = format)

    @Test fun five_latest_sources_share_one_web_slot_and_exclude_unsupported_file_types() {
        val books = listOf(book("epub", "epub", 60), book("photo", "png", 50), book("pdf", "pdf", 40),
            book("notes", "md", 30), book("other", "custom", 20), book("new", "docx", 12))
        val pages = listOf(ReadingSource(ReadingSourceKind.WEB, "latest", "Latest", 45),
            ReadingSource(ReadingSourceKind.WEB, "previous", "Previous", 35))
        assertEquals(listOf("epub", "latest", "pdf", "notes", "new"), recentReading(books, pages, null).map { it.target })
        assertEquals(listOf("new"), recentReading(books.takeLast(2), emptyList(), null).map { it.target })
    }

    @Test fun unsupported_external_files_are_removed_from_persisted_recent_sources() {
        val recent = listOf(
            ReadingSource(ReadingSourceKind.FILE, "/sdcard/Picture.png", "Picture.png", 30),
            ReadingSource(ReadingSourceKind.FILE, "/sdcard/Notes.txt", "Notes.txt", 20),
            ReadingSource(ReadingSourceKind.FILE, "/sdcard/page.xml", "page.xml", 10),
        )
        assertEquals(listOf("/sdcard/Notes.txt"), recentReading(emptyList(), recent, null).map { it.target })
    }

    @Test fun a_legacy_closed_document_remains_visible_without_an_open_timestamp() {
        assertEquals(listOf("old"), recentReading(listOf(book("old", "txt", 10), book("new", "pdf", 10)),
            emptyList(), "old").map { it.target })
    }
}
