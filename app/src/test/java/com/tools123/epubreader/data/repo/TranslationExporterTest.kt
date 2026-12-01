package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.epub.ChapterPrep
import com.tools123.epubreader.data.epub.ContainerParser
import com.tools123.epubreader.data.epub.EpubExtractor
import com.tools123.epubreader.data.epub.EpubWriter
import com.tools123.epubreader.data.epub.OpfParser
import com.tools123.epubreader.data.epub.TocParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TranslationExporterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun chapter(title: String, vararg paragraphs: Pair<String, Boolean>) = ExportChapter(
        title,
        paragraphs.map { (text, translated) -> ExportParagraph(text, translated) },
    )

    @Test
    fun header_comes_first_and_blank_lines_are_dropped() {
        val text = TranslationExporter.assemble(
            listOf("Book", "", "Translation: 英语"),
            listOf(chapter("Chapter 1", "Hello" to true)),
        )
        assertTrue(text.startsWith("Book\nTranslation: 英语\n"))
    }

    @Test
    fun every_chapter_gets_its_title_and_its_paragraphs() {
        val text = TranslationExporter.assemble(
            listOf("Book"),
            listOf(
                chapter("Chapter 1", "One" to true, "Two" to false),
                chapter("Chapter 2", "Three" to true),
            ),
        )
        val lines = text.lines()
        assertEquals(listOf("Chapter 1", "One", "Two", "Chapter 2", "Three"), lines.filter { line ->
            line.isNotBlank() && !line.startsWith("---") && line != "Book"
        })
    }

    @Test
    fun a_chapter_without_paragraphs_keeps_its_title() {
        val text = TranslationExporter.assemble(listOf("Book"), listOf(chapter("Blank")))
        assertTrue(text.contains("Blank"))
    }

    @Test
    fun file_name_stays_free_of_path_and_reserved_characters() {
        assertEquals("Unsouled Will Wight-英语.txt", TranslationExporter.fileNameOf("Unsouled / Will Wight", "英语"))
        assertEquals("My Book-ja.txt", TranslationExporter.fileNameOf("My   Book:*?", "ja"))
    }

    @Test
    fun file_name_falls_back_when_nothing_is_left() {
        assertEquals("translation.txt", TranslationExporter.fileNameOf("***", ""))
    }

    @Test
    fun file_name_is_capped() {
        val name = TranslationExporter.fileNameOf("x".repeat(200), "英语")
        assertFalse(name.contains("/"))
        assertTrue(name.length <= "x".repeat(80).length + "-英语.txt".length)
    }

    @Test
    fun every_kind_asks_for_the_type_and_extension_it_is_saved_as() {
        assertEquals("text/plain", TranslationExporter.mimeOf(ExportKind.TEXT))
        assertEquals("application/epub+zip", TranslationExporter.mimeOf(ExportKind.EPUB_PARALLEL))
        assertEquals("application/epub+zip", TranslationExporter.mimeOf(ExportKind.EPUB_TRANSLATION))
        assertEquals("txt", TranslationExporter.extensionOf(ExportKind.TEXT))
        assertEquals("epub", TranslationExporter.extensionOf(ExportKind.EPUB_PARALLEL))
        assertEquals("epub", TranslationExporter.extensionOf(ExportKind.EPUB_TRANSLATION))

        assertEquals(
            "Unsouled Will Wight-英语.epub",
            TranslationExporter.fileNameOf("Unsouled / Will Wight", "英语", TranslationExporter.extensionOf(ExportKind.EPUB_PARALLEL)),
        )
        assertEquals("Unsouled Will Wight-英语.txt", TranslationExporter.fileNameOf("Unsouled / Will Wight", "英语"))
    }

    private fun unit(pid: String, text: String, imageRef: String? = null) = TranslateUnit(pid, text, imageRef)

    private fun noPicture(reference: String): EpubWriter.Image? = null

    private fun picture(href: String): (String) -> EpubWriter.Image? = {
        EpubWriter.Image(href, "image/jpeg", byteArrayOf(1, 2, 3))
    }

    @Test
    fun a_parallel_chapter_puts_the_book_first_and_its_translation_after() {
        val units = listOf(unit("p0", "Hello"), unit("p1", "Never answered"))
        val result = TranslationExporter.epubChapter(
            "Chapter 1",
            units,
            mapOf("p0" to "你好"),
            ExportKind.EPUB_PARALLEL,
            ::noPicture,
        )
        assertEquals(
            listOf(
                EpubWriter.Paragraph("Hello", EpubWriter.CLASS_SOURCE),
                EpubWriter.Paragraph("-----"),
                EpubWriter.Paragraph("你好", EpubWriter.CLASS_TRANSLATION),
                EpubWriter.Paragraph("-----"),
                EpubWriter.Paragraph("Never answered", EpubWriter.CLASS_SOURCE),
            ),
            result.chapter.paragraphs,
        )
        assertEquals(1, result.translated)
        assertEquals(1, result.untranslated)
        assertEquals(0, result.imagesCarried)
        assertEquals(0, result.imagesDropped)
    }

    @Test
    fun a_translation_only_chapter_keeps_an_unanswered_paragraph_and_counts_it() {
        val units = listOf(unit("p0", "Hello"), unit("p1", "Never answered"))
        val result = TranslationExporter.epubChapter(
            "Chapter 1",
            units,
            mapOf("p0" to "你好"),
            ExportKind.EPUB_TRANSLATION,
            ::noPicture,
        )
        assertEquals(
            listOf(
                EpubWriter.Paragraph("你好", EpubWriter.CLASS_TRANSLATION),
                EpubWriter.Paragraph("Never answered", EpubWriter.CLASS_SOURCE),
            ),
            result.chapter.paragraphs,
        )
        assertEquals(1, result.translated)
        assertEquals(1, result.untranslated)
    }

    @Test
    fun a_page_picture_goes_into_the_file_when_the_book_folder_has_it() {
        val units = listOf(unit("p0", "7", imageRef = "pages/page-0007.jpg"))
        val result = TranslationExporter.epubChapter(
            "Page 7",
            units,
            emptyMap(),
            ExportKind.EPUB_TRANSLATION,
            picture("images/1.jpg"),
        )
        assertEquals(1, result.imagesCarried)
        assertEquals(0, result.imagesDropped)
        assertEquals(0, result.untranslated)
        assertEquals(listOf("images/1.jpg"), result.chapter.paragraphs.map { it.imageHref })
    }

    @Test
    fun a_page_picture_that_cannot_be_read_is_counted_instead_of_hidden() {
        val units = listOf(unit("p0", "7", imageRef = "pages/page-0007.jpg"))
        val result = TranslationExporter.epubChapter(
            "Page 7",
            units,
            emptyMap(),
            ExportKind.EPUB_TRANSLATION,
            ::noPicture,
        )
        assertEquals(0, result.imagesCarried)
        assertEquals(1, result.imagesDropped)
        assertTrue(result.chapter.paragraphs.isEmpty())
    }

    @Test
    fun a_translated_page_carries_its_picture_and_its_words() {
        val units = listOf(unit("p0", "7", imageRef = "pages/page-0007.jpg"))
        val result = TranslationExporter.epubChapter(
            "Page 7",
            units,
            mapOf("p0" to "第七页的正文"),
            ExportKind.EPUB_PARALLEL,
            picture("images/1.jpg"),
        )
        assertEquals(
            listOf(
                EpubWriter.Paragraph("", EpubWriter.CLASS_PAGE, "images/1.jpg"),
                EpubWriter.Paragraph("-----"),
                EpubWriter.Paragraph("第七页的正文", EpubWriter.CLASS_TRANSLATION),
                EpubWriter.Paragraph("-----"),
            ),
            result.chapter.paragraphs,
        )
        assertEquals(1, result.translated)
        assertEquals(0, result.untranslated)
        assertEquals(1, result.imagesCarried)
    }

    private fun unpack(chapters: List<EpubWriter.Chapter>, images: List<EpubWriter.Image> = emptyList()): File {
        val epub = File(tmp.root, "translation.epub")
        epub.writeBytes(
            EpubWriter.write(
                EpubWriter.Book(
                    identifier = "book-9",
                    title = "Unsouled",
                    author = "Will Wight",
                    language = "en",
                    description = "1 paragraph has no translation and keeps its original text",
                    chapters = chapters,
                    images = images,
                )
            )
        )
        val dest = File(tmp.root, "out")
        EpubExtractor.extract(epub, dest)
        return dest
    }

    @Test
    fun a_translation_only_package_loses_no_paragraph_of_the_book() {
        val units = listOf(
            unit("p0", "One <&>"),
            unit("p1", "Never answered"),
            unit("p2", "7", imageRef = "pages/page-0007.jpg"),
        )
        val images = mutableListOf<EpubWriter.Image>()
        val result = TranslationExporter.epubChapter(
            "Chapter & One",
            units,
            mapOf("p0" to "第一 <&> 段"),
            ExportKind.EPUB_TRANSLATION,
        ) { reference ->
            if (reference == "pages/page-0007.jpg") {
                EpubWriter.Image("images/1.jpg", "image/jpeg", byteArrayOf(9, 9)).also { images += it }
            } else {
                null
            }
        }
        assertEquals(1, result.translated)
        assertEquals(1, result.untranslated)
        assertEquals(1, result.imagesCarried)
        assertEquals(3, result.chapter.paragraphs.size)

        val root = unpack(listOf(result.chapter), images)
        val opf = OpfParser.parse(root, ContainerParser.findOpfPath(root))
        assertEquals(listOf("OEBPS/ch1.xhtml"), opf.spine.map { it.href })
        assertEquals(listOf("Chapter & One"), TocParser.parse(root, opf).map { it.title })

        val body = Jsoup.parseBodyFragment(ChapterPrep.prepare(File(root, opf.spine[0].href).readText()).html)
        assertEquals(listOf("第一 <&> 段", "Never answered"), body.select("p.src, p.tr").map { it.text() })
        assertEquals(listOf("images/1.jpg"), body.select("img").map { it.attr("src") })
        assertEquals(1, body.select("p.page").size)
    }

    @Test
    fun a_parallel_package_marks_the_two_languages_apart() {
        val units = listOf(unit("p0", "Hello"), unit("p1", "Never answered"))
        val result = TranslationExporter.epubChapter(
            "Chapter 1",
            units,
            mapOf("p0" to "你好"),
            ExportKind.EPUB_PARALLEL,
            ::noPicture,
        )
        val root = unpack(listOf(result.chapter))
        val opf = OpfParser.parse(root, ContainerParser.findOpfPath(root))
        val prepared = ChapterPrep.prepare(File(root, opf.spine[0].href).readText())
        val body = Jsoup.parseBodyFragment(prepared.html)

        assertEquals("Chapter 1", body.select("h1").first()?.text())
        assertEquals(listOf("Hello", "Never answered"), body.select("p.src").map { it.text() })
        assertEquals(listOf("你好"), body.select("p.tr").map { it.text() })
        assertEquals(listOf("src", "src"), body.select("p.src").map { it.className() })
        assertEquals(listOf("tr"), body.select("p.tr").map { it.className() })
    }
}
