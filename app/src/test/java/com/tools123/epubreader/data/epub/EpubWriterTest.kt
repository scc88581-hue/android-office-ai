package com.tools123.epubreader.data.epub

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

class EpubWriterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val pageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)

    private fun packageBook() = EpubWriter.Book(
        identifier = "book-1",
        title = "测试之书 <A&B>",
        author = "张三 & 李四",
        language = "zh-CN",
        description = "另有 1 段没有译文，保留原文",
        chapters = listOf(
            EpubWriter.Chapter(
                "第一章 <1>",
                listOf(
                    EpubWriter.Paragraph("原文一段", EpubWriter.CLASS_SOURCE),
                    EpubWriter.Paragraph("译文一段", EpubWriter.CLASS_TRANSLATION),
                    EpubWriter.Paragraph("", EpubWriter.CLASS_PAGE, "images/1.jpg"),
                ),
            ),
            EpubWriter.Chapter("第二章", listOf(EpubWriter.Paragraph("第二段 & 第三段", EpubWriter.CLASS_SOURCE))),
        ),
        images = listOf(EpubWriter.Image("images/1.jpg", "image/jpeg", pageBytes)),
    )

    private fun unpacked(book: EpubWriter.Book = packageBook()): File {
        val epub = File(tmp.root, "exported.epub")
        epub.writeBytes(EpubWriter.write(book))
        val dest = File(tmp.root, "out")
        EpubExtractor.extract(epub, dest)
        return dest
    }

    private fun parsePackage(root: File): OpfDocument = OpfParser.parse(root, ContainerParser.findOpfPath(root))

    @Test
    fun mimetype_is_the_first_entry_stored_and_exact() {
        val epub = File(tmp.root, "exported.epub")
        epub.writeBytes(EpubWriter.write(packageBook()))
        ZipInputStream(epub.inputStream()).use { zip ->
            val first = zip.nextEntry ?: throw AssertionError("expected an entry")
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            assertNull(first.extra)
            assertNull(first.comment)
            val content = zip.readBytes()
            assertEquals("application/epub+zip", String(content, Charsets.US_ASCII))
            assertEquals(20, content.size)
            assertEquals(20L, first.size)
            assertEquals(first.size, first.compressedSize)

            val names = listOf(first.name) + generateSequence { zip.nextEntry }.map { it.name }.toList()
            assertEquals("mimetype", names.first())
            assertTrue(names.containsAll(listOf("META-INF/container.xml", "OEBPS/content.opf", "OEBPS/toc.ncx")))
        }
    }

    @Test
    fun the_package_opens_with_the_parsers_that_read_a_book() {
        val root = unpacked()
        val opf = parsePackage(root)

        assertEquals("OEBPS/content.opf", ContainerParser.findOpfPath(root))
        assertEquals("测试之书 <A&B>", opf.metadata.title)
        assertEquals("张三 & 李四", opf.metadata.author)
        assertEquals("zh-CN", opf.metadata.language)
        assertEquals(listOf("application/xhtml+xml", "application/xhtml+xml"), opf.spine.map { it.mediaType })
        assertEquals(listOf("OEBPS/ch1.xhtml", "OEBPS/ch2.xhtml"), opf.spine.map { it.href })
        assertEquals("OEBPS/toc.ncx", opf.ncxPath)
        assertEquals(listOf("OEBPS/images/1.jpg"), opf.manifest.filter { it.mediaType == "image/jpeg" }.map { it.href })
        assertTrue(File(root, "OEBPS/images/1.jpg").readBytes().contentEquals(pageBytes))
    }

    @Test
    fun the_table_of_contents_names_every_chapter_in_reading_order() {
        val root = unpacked()
        val opf = parsePackage(root)
        val toc = TocParser.parse(root, opf)
        assertEquals(listOf("第一章 <1>", "第二章"), toc.map { it.title })
        assertEquals(opf.spine.map { it.href }, toc.map { it.href })
    }

    @Test
    fun a_chapter_keeps_its_title_its_paragraphs_and_its_page() {
        val root = unpacked()
        val opf = parsePackage(root)
        val first = ChapterPrep.prepare(File(root, opf.spine[0].href).readText())
        val body = Jsoup.parseBodyFragment(first.html)

        assertEquals("第一章 <1>", body.select("h1").first()?.text())
        assertEquals(listOf("原文一段"), body.select("p.src").map { it.text() })
        assertEquals(listOf("译文一段"), body.select("p.tr").map { it.text() })
        assertEquals(listOf("images/1.jpg"), body.select("img").map { it.attr("src") })
        assertTrue(first.plainText.contains("原文一段"))
        assertTrue(first.plainText.contains("译文一段"))

        val second = ChapterPrep.prepare(File(root, opf.spine[1].href).readText())
        assertEquals("第二段 & 第三段", Jsoup.parseBodyFragment(second.html).select("p.src").first()?.text())
    }

    @Test
    fun an_angle_bracket_in_a_title_or_a_paragraph_stays_words() {
        val root = unpacked()
        val raw = File(root, "OEBPS/ch1.xhtml").readText()
        assertTrue(raw.contains("<h1>第一章 &lt;1&gt;</h1>"))
        assertTrue(File(root, "OEBPS/content.opf").readText().contains("<dc:title>测试之书 &lt;A&amp;B&gt;</dc:title>"))

        val entries = TocParser.parse(root, parsePackage(root))
        assertEquals("第一章 <1>", entries.first().title)
    }

    @Test
    fun markup_written_by_a_book_or_a_model_cannot_open_an_element() {
        val book = EpubWriter.Book(
            identifier = "book-2",
            title = "书",
            author = null,
            language = null,
            chapters = listOf(
                EpubWriter.Chapter(
                    "第一章",
                    listOf(
                        EpubWriter.Paragraph(
                            "注意 <em>强调</em> <script>alert(1)</script> & 结束",
                            cssClass = "src\" onload=\"evil()",
                            imageHref = "images/1\".jpg",
                        ),
                    ),
                ),
            ),
        )
        val raw = File(unpacked(book), "OEBPS/ch1.xhtml").readText()
        val doc = Jsoup.parse(raw, "", Parser.xmlParser())
        val blocks = doc.select("p")
        assertEquals(2, blocks.size)
        val page = blocks[0]
        val words = blocks[1]

        assertEquals("", page.text())
        assertEquals(listOf("images/1\".jpg"), page.select("img").map { it.attr("src") })
        assertEquals("注意 <em>强调</em> <script>alert(1)</script> & 结束", words.text())
        assertEquals("src\" onload=\"evil()", words.attr("class"))
        assertFalse(doc.body().getAllElements().any { it.hasAttr("onload") })
        assertEquals(emptyList<String>(), doc.select("script").map { it.text() })
    }

    @Test
    fun the_escaper_holds_every_mark_up_character_a_value_can_carry() {
        assertEquals(
            "a &lt;b&gt; &amp; &quot;c&quot; &apos;d&apos;",
            EpubWriter.xmlEscape("a <b> & \"c\" 'd'"),
        )
        assertEquals("ab", EpubWriter.xmlEscape("a\u0000b"))
        assertEquals("a\u0009b\u000Ac", EpubWriter.xmlEscape("a\tb\nc"))
        assertEquals("", EpubWriter.xmlEscape(""))
    }
}
