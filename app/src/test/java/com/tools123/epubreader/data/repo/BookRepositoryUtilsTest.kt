package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.epub.ChapterPrep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup
import java.io.File

class BookRepositoryUtilsTest {

    @Test
    fun chapter_base_url_for_root_level_href() {
        assertEquals(
            "https://appassets.androidplatform.net/book/book-1/extracted/",
            BookRepository.chapterBaseUrl("book-1", "ch1.xhtml"),
        )
    }

    @Test
    fun chapter_file_cannot_leave_the_extracted_folder() {
        val root = File("build/chapter-root").apply { mkdirs() }
        val chapter = File(root, "chapters").apply { mkdirs() }
        File(chapter, "ch.xhtml").writeText("ok")
        val inside = BookRepository.resolveChapterFile(root, "chapters/ch.xhtml")
        assertEquals("ch.xhtml", inside?.name)
        assertNull(BookRepository.resolveChapterFile(root, "../secret.txt"))
        val outside = File(System.getProperty("java.io.tmpdir"), "epub-outside-${System.nanoTime()}.txt")
        assertNull(BookRepository.resolveChapterFile(root, outside.absolutePath))
    }

    @Test
    fun move_replacing_keeps_the_destination_when_rename_cannot() {
        val source = File.createTempFile("incoming", ".tmp")
        source.writeText("book-bytes")
        val targetDir = File("build/move-target").apply { mkdirs() }
        val target = File(targetDir, "book.epub")
        if (target.exists()) target.delete()
        moveReplacing(source, target)
        assertEquals("book-bytes", target.readText())
        assertTrue(!source.exists())
        target.delete()
    }

    @Test
    fun chapter_base_url_for_deep_href() {
        assertEquals(
            "https://appassets.androidplatform.net/book/book-1/extracted/OEBPS/text/",
            BookRepository.chapterBaseUrl("book-1", "OEBPS/text/ch2.xhtml"),
        )
    }

    @Test
    fun extracted_units_match_every_pid_once() {
        val prepared = ChapterPrep.prepare(
            """<html><body><h1>标题</h1><div>第一段。</div>
<div><p>第二段。</p></div><p>   </p><img src="a.jpg"/></body></html>""",
        )
        val units = BookRepository.extractUnits(prepared.html)
        val expected = Jsoup.parseBodyFragment(prepared.html)
            .select("[data-pid]")
            .filter { it.text().isNotBlank() }

        assertEquals(expected.size, units.size)
        assertEquals(expected.map { it.attr("data-pid") }, units.map { it.pid })
        assertEquals(expected.map { it.text().trim() }, units.map { it.text })
        assertEquals(units.size, units.map { it.pid }.distinct().size)
        assertEquals(prepared.pidCount, units.size)
    }

    @Test
    fun picture_pages_keep_their_unit_and_point_at_their_picture() {
        val prepared = ChapterPrep.prepare(
            """<body><p class="pdf-page"><img class="pdf-page" src="../pages/page-0007.jpg"/>""" +
                """<span class="pdf-page-num">7</span></p></body>""",
        )
        val units = BookRepository.extractUnits(prepared.html, picturePages = true)

        assertEquals(1, units.size)
        assertEquals("7", units.first().text)
        assertEquals("pages/page-0007.jpg", units.first().imageRef)
    }

    @Test
    fun a_picture_page_without_a_picture_of_its_own_is_dropped() {
        val prepared = ChapterPrep.prepare("""<body><p class="pdf-page">7</p></body>""")
        val units = BookRepository.extractUnits(prepared.html, picturePages = true)

        assertTrue(units.isEmpty())
    }

    @Test
    fun a_text_chapter_asks_for_no_picture() {
        val prepared = ChapterPrep.prepare("""<body><p>第一段。</p><img src="a.jpg"/><p>第二段。</p></body>""")
        val units = BookRepository.extractUnits(prepared.html)

        assertEquals(listOf("第一段。", "第二段。"), units.map { it.text })
        assertTrue(units.all { it.imageRef == null })
    }
}
