package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookFormatsTest {

    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    @Test
    fun extension_names_the_format_in_any_case() {
        assertEquals(BookFormat.EPUB, BookFormats.fromFileName("Book.EPUB"))
        assertEquals(BookFormat.PDF, BookFormats.fromFileName("论文.pdf"))
        assertEquals(BookFormat.DOCX, BookFormats.fromFileName("report.docx"))
        assertEquals(BookFormat.HTML, BookFormats.fromFileName("page.HTM"))
        assertEquals(BookFormat.HTML, BookFormats.fromFileName("page.xhtml"))
        assertEquals(BookFormat.TXT, BookFormats.fromFileName("notes.txt"))
        assertEquals(BookFormat.MARKDOWN, BookFormats.fromFileName("README.md"))
        assertEquals(BookFormat.MARKDOWN, BookFormats.fromFileName("notes.markdown"))
        assertEquals(BookFormat.JSON, BookFormats.fromFileName("data.json"))
        assertEquals(BookFormat.XLSX, BookFormats.fromFileName("sheet.XLSX"))
        assertEquals(BookFormat.PPTX, BookFormats.fromFileName("deck.pptx"))
    }

    @Test
    fun a_name_without_an_extension_has_no_format_yet() {
        assertNull(BookFormats.fromFileName("book"))
        assertNull(BookFormats.fromFileName("archive."))
        assertNull(BookFormats.fromFileName(""))
        assertEquals(BookFormat.ZIP, BookFormats.fromFileName("mystery.zip"))
        assertEquals(BookFormat.AZW3, BookFormats.fromFileName("book.KF8"))
    }

    @Test
    fun bytes_recognise_a_file_whose_name_says_nothing() {
        assertEquals(BookFormat.PDF, BookFormats.detect("book", bytes("%PDF-1.7 % binary comment")))
        assertEquals(BookFormat.HTML, BookFormats.detect("page", bytes("<html lang=\"en\"><body>hi</body></html>")))
        assertEquals(BookFormat.HTML, BookFormats.detect("page", bytes("<!DOCTYPE html><html></html>")))
        assertEquals(BookFormat.JSON, BookFormats.detect("data", bytes("{\"title\":\"a\"}")))
        assertEquals(BookFormat.JSON, BookFormats.detect("data", bytes("[1,2,3]")))
        assertNull(BookFormats.detect("notes", bytes("Just a paragraph of words.")))
    }

    @Test
    fun a_name_beats_the_bytes_of_the_same_file() {
        assertEquals(BookFormat.TXT, BookFormats.detect("notes.txt", bytes("{\"not\":\"json\"}")))
    }

    @Test
    fun a_zip_is_only_a_docx_when_the_word_part_is_inside() {
        assertNull(BookFormats.sniff(bytes("PK\u0003\u0004 mimetypeapplication/epub+zip")))
        assertEquals(BookFormat.DOCX, BookFormats.sniff(bytes("PK\u0003\u0004 word/document.xml")))
        assertEquals(BookFormat.XLSX, BookFormats.sniff(bytes("PK\u0003\u0004 xl/workbook.xml")))
        assertEquals(BookFormat.PPTX, BookFormats.sniff(bytes("PK\u0003\u0004 ppt/presentation.xml")))
    }

    @Test
    fun the_source_file_keeps_a_name_the_reader_can_find_again() {
        assertEquals("book.pdf", BookFormats.sourceName(BookFormat.PDF))
        assertEquals("book.epub", BookFormats.sourceName(BookFormat.EPUB))
        assertEquals("book.md", BookFormats.sourceName(BookFormat.MARKDOWN))
    }

    @Test
    fun the_picker_offers_every_format_it_can_read() {
        val offered = BookFormats.PICKER_MIME_TYPES
        assertTrue(offered.contains("application/epub+zip"))
        assertTrue(offered.contains("application/pdf"))
        assertTrue(offered.contains("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertTrue(offered.contains("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertTrue(offered.contains("application/vnd.openxmlformats-officedocument.presentationml.presentation"))
        assertTrue(offered.contains("text/plain"))
        assertTrue(offered.contains("text/markdown"))
        assertTrue(offered.contains("application/json"))
        assertTrue(offered.contains("application/octet-stream"))
    }
}
