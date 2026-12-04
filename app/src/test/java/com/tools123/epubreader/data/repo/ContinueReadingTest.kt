package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.BookEntity
import org.junit.Assert.*
import org.junit.Test

class ContinueReadingTest {
    private fun book(id: String, format: String, opened: Long = 20) =
        BookEntity(id, id, null, null, null, "/$id", 1, 10, opened, format = format)

    @Test fun legacy_web_history_leaves_all_five_slots_for_supported_local_documents() {
        val books = listOf(book("epub", "epub", 60), book("photo", "png", 50), book("pdf", "pdf", 40),
            book("notes", "md", 30), book("other", "custom", 20), book("new", "docx", 12))
        val saved = """[
            {"kind":"ARCHIVE","target":"/local/book","title":"Book.zip","opened":55},
            {"kind":"WEB","target":"https://example.org","title":"Website","opened":70},
            {"kind":"FILE","target":"/local/offline.html","title":"Offline HTML","opened":45}
        ]"""
        val sources = readRecentSources(saved)
        assertEquals(listOf(ReadingSourceKind.ARCHIVE, ReadingSourceKind.FILE), sources.map { it.kind })
        assertEquals(listOf("epub", "/local/book", "/local/offline.html", "pdf", "notes"),
            recentReading(books, sources, null).map { it.target })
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
