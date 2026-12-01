package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.StubUiText
import com.tools123.epubreader.data.epub.EpubExtractor
import com.tools123.epubreader.data.epub.EpubFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EpubBookBuilderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun extracted(): File {
        val epub = File(tmp.root, "book.epub")
        EpubFixtures.writeValidEpub(epub)
        val dest = File(tmp.root, "out")
        EpubExtractor.extract(epub, dest)
        return dest
    }

    @Test
    fun indexed_epub_reads_assets_from_original_after_cache_eviction() {
        val root = extracted()
        val source = File(tmp.root, "book.epub")
        val cache = File(tmp.root, "cache")
        val chapter = "OEBPS/ch1.xhtml"
        val expected = File(root, chapter).readText()
        IndexedEpub.compact(root, source, cache)
        assertFalse(File(root, chapter).exists())
        assertTrue(File(root, "META-INF/container.xml").isFile)
        assertEquals(expected, IndexedEpub.resource(root, chapter)!!.readText())
        assertTrue(cache.deleteRecursively())
        assertEquals(expected, IndexedEpub.resource(root, chapter)!!.readText())
        assertTrue(source.isFile)
        assertEquals(null, IndexedEpub.resource(root, "../book.epub"))
    }

    @Test
    fun builds_chapters_from_spine_with_toc_titles() {
        val book = EpubBookBuilder.build(extracted(), StubUiText())
        assertEquals("测试之书", book.title)
        assertEquals(2, book.chapters.size)
        assertEquals(listOf("OEBPS/ch1.xhtml", "OEBPS/text/ch2.xhtml"), book.chapters.map { it.href })
        assertEquals("第一章", book.chapters[0].title)
        assertEquals("第二章", book.chapters[1].title)
        assertTrue(book.chapters[0].plainText.contains("第一段。"))
    }

    @Test
    fun resolves_cover_file() {
        val book = EpubBookBuilder.build(extracted(), StubUiText())
        assertNotNull(book.coverFile)
        assertEquals("cover.jpg", book.coverFile!!.name)
    }

    @Test
    fun a_spine_that_names_one_file_twice_keeps_one_chapter_each() {
        val root = extracted()
        val opf = File(root, "OEBPS/content.opf")
        opf.writeText(
            opf.readText().replace("""<itemref idref="c2"/>""", """<itemref idref="c1"/><itemref idref="c2"/>"""),
        )
        val book = EpubBookBuilder.build(root, StubUiText())
        assertEquals(listOf("OEBPS/ch1.xhtml", "OEBPS/text/ch2.xhtml"), book.chapters.map { it.href })
    }

    @Test
    fun marks_missing_chapter_file_with_error_flag() {
        val root = extracted()
        File(root, "OEBPS/ch1.xhtml").delete()
        val book = EpubBookBuilder.build(root, StubUiText())
        assertEquals(2, book.chapters.size)
        assertTrue(book.chapters[0].hasError)
        assertTrue(book.chapters[0].plainText.isEmpty())
        assertFalse(book.chapters[1].hasError)
    }
}
