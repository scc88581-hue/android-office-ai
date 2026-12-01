package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.repo.BookTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShelfFilesTest {

    @Test
    fun recent_prewarm_requires_exactly_one_type_including_non_wasm_files() {
        fun rows(vararg formats: String) = ShelfFiles.visible(formats.mapIndexed { index, format ->
            book("$index", "test", format = format, lastOpenedAt = 20)
        }, ShelfFilter.ALL)
        assertEquals(null, recentEngine(emptyList()))
        assertEquals(com.tools123.epubreader.ui.reader.CraftEngine.WORD, recentEngine(rows("docx", "docx")))
        assertEquals(com.tools123.epubreader.ui.reader.CraftEngine.GRID, recentEngine(rows("xlsx")))
        assertEquals(null, recentEngine(rows("docx", "pdf")))
        assertEquals(null, recentEngine(rows("docx", "txt")))
        assertEquals(null, recentEngine(rows("epub")))
    }

    @Test
    fun recently_imported_files_are_not_recently_used() {
        val imported = book("a", "test", lastOpenedAt = 10).copy(addedAt = 10)
        val opened = imported.copy(id = "b", lastOpenedAt = 11)
        val rows = ShelfFiles.visible(listOf(imported, opened), ShelfFilter.ALL)
        assertEquals(listOf("b"), rows.filter { it.wasUsed() }.map { it.id })
    }

    @Test
    fun recent_use_sorts_ahead_of_the_title() {
        val older = book("a", "Zebra", lastOpenedAt = 10)
        val newer = book("b", "Alpha", lastOpenedAt = 20)
        val rows = ShelfFiles.visible(listOf(older, newer), ShelfFilter.ALL)
        assertEquals(listOf("b", "a"), rows.map { it.id })
    }

    @Test
    fun txt_filter_includes_markdown_and_json() {
        val books = listOf(
            book("t", "notes", format = "txt"),
            book("m", "readme", format = "markdown"),
            book("j", "config", format = "json"),
        )
        val txt = ShelfFiles.visible(books, ShelfFilter.TXT)
        assertEquals(setOf("t", "m", "j"), txt.map { it.id }.toSet())
        val all = ShelfFiles.visible(books, ShelfFilter.ALL)
        assertEquals(setOf("t", "m", "j"), all.map { it.id }.toSet())
        val markdown = ShelfFiles.visible(books, ShelfFilter.MARKDOWN)
        assertEquals(listOf("m"), markdown.map { it.id })
        listOf("notes.txt", "README.md", "notes.markdown", "config.JSON").forEach {
            assertTrue(it, matchesDeviceType(it, ShelfFilter.TXT))
        }
        assertFalse(matchesDeviceType("book.docx", ShelfFilter.TXT))
    }

    @Test
    fun placeholder_mark_names_the_file_type() {
        // Each document family has a distinct mark.
        val marks = (BookFormat.entries.filter { it != BookFormat.MOBI && it != BookFormat.AZW3 && it != BookFormat.DOC && it != BookFormat.CSV } + null).map { ShelfFiles.coverIcon(it) }
        assertEquals(ShelfFiles.coverIcon(BookFormat.DOCX), ShelfFiles.coverIcon(BookFormat.DOC))
        assertEquals(ShelfFiles.coverIcon(BookFormat.XLSX), ShelfFiles.coverIcon(BookFormat.CSV))
        assertTrue(marks.none { it == 0 })
        assertEquals(marks.distinct().size, marks.size)
    }

    @Test
    fun office_filters_match_only_their_format() {
        val books = listOf(
            book("w", "w", format = "docx"),
            book("x", "x", format = "xlsx"),
            book("p", "p", format = "pptx"),
        )
        assertEquals(listOf("w"), ShelfFiles.visible(books, ShelfFilter.WORD).map { it.id })
        assertEquals(listOf("x"), ShelfFiles.visible(books, ShelfFilter.EXCEL).map { it.id })
        assertEquals(listOf("p"), ShelfFiles.visible(books, ShelfFilter.PPT).map { it.id })
    }

    @Test
    fun editable_formats_include_the_ones_the_editor_rewrites() {
        assertTrue(ShelfFiles.editable(com.tools123.epubreader.data.document.BookFormat.MARKDOWN))
        for (format in com.tools123.epubreader.data.document.BookFormat.entries.filter { it.usesOfficeViewer }) {
            assertFalse(ShelfFiles.editable(format))
        }
        assertFalse(ShelfFiles.editable(com.tools123.epubreader.data.document.BookFormat.HTML))
        assertFalse(ShelfFiles.editable(null))
    }

    @Test
    fun sizes_use_a_short_unit() {
        assertEquals("0 B", ShelfFiles.formatBytes(0))
        assertEquals("1023 B", ShelfFiles.formatBytes(1023))
        assertEquals("1.5 KB", ShelfFiles.formatBytes(1536))
        assertEquals("2.0 KB", ShelfFiles.formatBytes(2048))
        assertEquals("10 KB", ShelfFiles.formatBytes(10 * 1024))
        assertEquals("1.5 MB", ShelfFiles.formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun translated_copy_is_left_out_of_the_file_list() {
        val books = listOf(
            book("a", "Unsouled"),
            book("b", "Unsouled-简体中文"),
        )
        val languages = ShelfFiles.translationLanguages(
            listOf(BookTask("a", "Unsouled", 12, 12, complete = true, language = "简体中文")),
            "简体中文",
        )
        val shown = ShelfFiles.visible(books, ShelfFilter.ALL, hiddenLanguages = languages)
        assertEquals(listOf("a"), shown.map { it.id })
        val without = ShelfFiles.visible(books, ShelfFilter.ALL)
        assertEquals(setOf("a", "b"), without.map { it.id }.toSet())
    }

    @Test
    fun only_a_real_language_suffix_marks_a_translation() {
        val languages = setOf("简体中文", "英语")
        assertFalse(ShelfFiles.isTranslationExport("Unsouled", languages))
        assertFalse(ShelfFiles.isTranslationExport("Unsouled-", languages))
        assertFalse(ShelfFiles.isTranslationExport("Unsouled-epub", languages))
        assertTrue(ShelfFiles.isTranslationExport("Unsouled-英语", languages))
        assertTrue(ShelfFiles.isTranslationExport("Moby Dick-English", setOf("English")))
    }

    @Test
    fun six_orders_use_file_metadata_and_keep_unknown_sizes_last() {
        val a = File.createTempFile("sort-a", ".txt")
        val b = File.createTempFile("sort-b", ".txt")
        try {
            a.writeText("aaaa"); b.writeText("b")
            a.setLastModified(100000); b.setLastModified(200000)
            val books = listOf(book("a", "Alpha").copy(filePath = a.path), book("b", "Beta").copy(filePath = b.path))
            val expected = mapOf(ShelfSort.MODIFIED to listOf("b", "a"), ShelfSort.MODIFIED_ASC to listOf("a", "b"),
                ShelfSort.SIZE to listOf("a", "b"), ShelfSort.SIZE_ASC to listOf("b", "a"),
                ShelfSort.NAME to listOf("a", "b"), ShelfSort.NAME_DESC to listOf("b", "a"))
            expected.forEach { (sort, ids) -> assertEquals(ids, ShelfFiles.visible(books, ShelfFilter.ALL, sort).map { it.id }) }
        } finally { a.delete(); b.delete() }
    }

    @Test fun recentSortUsesReadingTimeInsteadOfModificationTimeOrTitle() {
        val older = book("a", "Alpha", lastOpenedAt = 10)
        val newer = book("b", "Zebra", lastOpenedAt = 20)
        val rows = ShelfFiles.visible(listOf(older, newer), ShelfFilter.RECENT, ShelfSort.RECENT)
        assertEquals(listOf("b", "a"), rows.map { it.id })
    }

    @Test fun recentlyAddedUsesCreationTimeAndHasNoTwentyFileLimit() {
        val now = 200_000_000L
        val books = (1..25).map { book("$it", "File $it", "docx", now - it).copy(addedAt = now - 100 + it) }
        val all = ShelfFiles.visible(books, ShelfFilter.RECENT, ShelfSort.NAME)
        val recent = ShelfFiles.recentlyAdded(all, now)
        assertEquals(25, recent.size)
        assertEquals((25 downTo 1).map { "$it" }, recent.map { it.id })
        assertEquals(all.map { it.title }.sorted(), all.map { it.title })
    }

    @Test fun recentlyAddedExcludesExpiredAndFutureEntriesAndIncludesUnopened() {
        val now = 200_000_000L
        val day = 86_400_000L
        val books = listOf(
            book("expired", "Expired", lastOpenedAt = now).copy(addedAt = now - day),
            book("inside", "Inside", lastOpenedAt = 0).copy(addedAt = now - day + 1),
            book("future", "Future").copy(addedAt = now + 1),
            book("new", "New", "pdf", lastOpenedAt = 0).copy(addedAt = now),
        )
        val all = ShelfFiles.visible(books, ShelfFilter.RECENT)
        assertEquals(listOf("new", "inside"), ShelfFiles.recentlyAdded(all, now).map { it.id })
        assertEquals(listOf("new"), ShelfFiles.filterRows(ShelfFiles.recentlyAdded(all, now), ShelfFilter.PDF).map { it.id })
        assertTrue(ShelfFiles.recentlyAdded(all, now + day + 2).isEmpty())
    }

    @Test fun deviceTypeFilteringMatchesDocuments() {
        assertTrue(matchesDeviceType("REPORT.DOCX", ShelfFilter.WORD))
        assertTrue(matchesDeviceType("REPORT.DOC", ShelfFilter.WORD))
        assertFalse(ShelfFiles.editable(BookFormat.DOC))
        assertEquals("book.doc", com.tools123.epubreader.data.document.BookFormats.sourceName(BookFormat.DOC))
        assertFalse(matchesDeviceType("report.pdf", ShelfFilter.WORD))
        assertTrue(matchesDeviceType("anything.bin", null))
    }

    private fun book(
        id: String,
        title: String,
        format: String = "epub",
        lastOpenedAt: Long = 0,
    ) = BookEntity(
        id = id,
        title = title,
        author = null,
        language = null,
        coverPath = null,
        filePath = File("missing-$id").path,
        chapterCount = 1,
        addedAt = 1,
        lastOpenedAt = lastOpenedAt,
        format = format,
    )
}
