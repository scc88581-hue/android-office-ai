package com.tools123.epubreader.data.document

import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.StubUiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentConverterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val uiText = StubUiText()

    private fun file(name: String, content: String): File = tmp.newFile(name).apply { writeText(content) }

    private fun converted(format: BookFormat, name: String, content: String): ConvertedDocument =
        DocumentConverter.convert(format, file(name, content), tmp.newFolder("extracted-$format"), uiText)

    @Test
    fun plain_text_breaks_at_its_own_chapter_headings() {
        val document = converted(
            BookFormat.TXT,
            "book.txt",
            """
            第一章 开始

            第一段。
            第二段。

            第二章 结束

            正文在这里。
            """.trimIndent(),
        )

        assertEquals("book", document.title)
        assertEquals(2, document.chapters.size)
        assertEquals("第一章 开始", document.chapters[0].title)
        assertEquals("第二章 结束", document.chapters[1].title)
        assertTrue(document.chapters[0].bodyHtml.contains("第一段"))
        assertTrue(document.chapters[0].bodyHtml.contains("第二段"))
        assertTrue(document.chapters[1].bodyHtml.contains("正文在这里"))
    }

    @Test
    fun a_text_file_without_headings_still_becomes_one_chapter() {
        val document = converted(BookFormat.TXT, "note.txt", "只有一段话。\n它没有标题。")
        assertEquals(1, document.chapters.size)
        assertEquals("chapter_fallback_title(1)", document.chapters[0].title)
    }

    @Test
    fun markdown_import_keeps_source_for_the_dedicated_viewer() {
        val document = converted(
            BookFormat.MARKDOWN,
            "notes.md",
            """
            ## Chapter One

            Some *words* here.

            ## Chapter Two

            More words.
            """.trimIndent(),
        )

        assertEquals("notes", document.title)
        assertEquals(1, document.chapters.size)
        assertTrue(document.chapters[0].bodyHtml.contains("## Chapter One"))
        assertTrue(document.chapters[0].bodyHtml.contains("## Chapter Two"))
        assertTrue(document.chapters[0].bodyHtml.contains("words"))
    }

    @Test
    fun html_keeps_its_title_and_its_language() {
        val document = converted(
            BookFormat.HTML,
            "page.html",
            """
            <html lang="fr"><head><title>The Document</title></head>
            <body><h2>Opening</h2><p>Bonjour.</p><script>evil()</script></body></html>
            """.trimIndent(),
        )

        assertEquals("The Document", document.title)
        assertEquals("fr", document.language)
        assertEquals(listOf("Opening"), document.chapters.map { it.title })
        assertTrue(document.chapters[0].bodyHtml.contains("Bonjour."))
        assertTrue(!document.chapters[0].bodyHtml.contains("evil"))
    }

    @Test
    fun html_keeps_words_that_sit_beside_a_nested_block() {
        val parsed = HtmlDocumentConverter.convert(
            "<section>Hello<div><p>World</p></div> tail</section>",
        )
        val body = parsed.blocks.joinToString("\n") { it.html }
        assertTrue(body.contains("Hello"))
        assertTrue(body.contains("World"))
        assertTrue(body.contains("tail"))
    }

    @Test
    fun json_turns_its_keys_into_headings_and_its_values_into_paragraphs() {
        val document = converted(
            BookFormat.JSON,
            "data.json",
            """{"summary":{"intro":"First paragraph.","more":"Second paragraph."}}""",
        )

        assertEquals("data", document.title)
        assertTrue(document.chapters.isNotEmpty())
        val body = document.chapters.joinToString("\n") { it.bodyHtml }
        assertTrue(body.contains("First paragraph."))
        assertTrue(body.contains("Second paragraph."))
    }

    @Test
    fun text_that_is_not_json_is_kept_as_words_rather_than_dropped() {
        val document = converted(BookFormat.JSON, "broken.json", "{ this is not json ")
        assertTrue(document.chapters[0].bodyHtml.contains("this is not json"))
    }

    @Test
    fun docx_paragraphs_and_heading_styles_survive_the_zip() {
        val source = tmp.newFile("report.docx")
        ZipOutputStream(source.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter One</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Hello from Word.</w:t></w:r></w:p>
                  </w:body>
                </w:document>
                """.trimIndent().toByteArray(Charsets.UTF_8),
            )
            zip.closeEntry()
        }

        val document = DocumentConverter.convert(BookFormat.DOCX, source, tmp.newFolder("extracted-docx"), uiText)

        assertEquals("report", document.title)
        assertEquals(listOf("Chapter One"), document.chapters.map { it.title })
        assertTrue(document.chapters[0].bodyHtml.contains("Hello from Word."))
    }

    @Test
    fun a_zip_without_the_word_part_is_reported_as_such() {
        val source = tmp.newFile("other.docx")
        ZipOutputStream(source.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("word/notes.xml"))
            zip.write("<notes/>".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val failure = assertThrows(LocalizedException::class.java) {
            DocumentConverter.convert(BookFormat.DOCX, source, tmp.newFolder("extracted-other"), uiText)
        }
        assertEquals("error_docx_no_document", uiText.get(failure.text))
    }

    @Test
    fun a_file_with_nothing_to_read_is_reported_instead_of_making_an_empty_book() {
        val failure = assertThrows(LocalizedException::class.java) {
            converted(BookFormat.TXT, "empty.txt", "   \n\n  \n")
        }
        assertEquals("error_document_empty", uiText.get(failure.text).substringBefore("(").ifBlank { uiText.get(failure.text) })
    }

    @Test
    fun an_epub_never_goes_through_the_text_converters() {
        val failure = assertThrows(LocalizedException::class.java) {
            converted(BookFormat.EPUB, "book.epub", "PK\u0003\u0004")
        }
        assertEquals("error_format_unsupported", uiText.get(failure.text).substringBefore("("))
    }

    @Test
    fun a_long_chapter_is_cut_at_a_block_boundary_and_named_after_itself() {
        val filler = "x".repeat(5_000)
        val blocks = listOf(DocumentBlocks.heading(1, "Beginning")) +
            (1..6).map { DocumentBlocks.text("$filler $it") }

        val chapters = Chapterizer.chapterize(blocks, uiText)

        assertTrue("expected the chapter to be split, got ${chapters.size}", chapters.size > 1)
        assertEquals("Beginning", chapters.first().title)
        assertEquals("chapter_part_title(Beginning, 2)", chapters[1].title)
    }
}
