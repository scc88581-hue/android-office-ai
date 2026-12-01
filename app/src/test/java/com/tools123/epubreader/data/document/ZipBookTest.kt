package com.tools123.epubreader.data.document

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipBookTest {
    @get:Rule val temp = TemporaryFolder()
    private fun zip(vararg entries: Pair<String, String>): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out -> entries.forEach { (path, text) ->
            out.putNextEntry(ZipEntry(path)); out.write(text.toByteArray()); out.closeEntry()
        } }
    }
    @Test fun gutenberg_html_bundle_keeps_text_and_local_images() {
        val source = ZipBook.unpack(zip("pg1/pg1.html" to "<html><title>A book</title><body><h1>Chapter</h1><p>Hello world<img src='images/a.png'></p></body></html>",
            "pg1/images/a.png" to "image"), temp.newFolder())
        assertEquals(BookFormat.EPUB, source.format)
        java.util.zip.ZipFile(source.file).use { z ->
            assertNotNull(z.getEntry("pg1/images/a.png"))
            assertTrue(z.getInputStream(z.getEntry("pg1/pg1.html")).bufferedReader().readText().contains("Hello world"))
            assertNotNull(z.getEntry("META-INF/container.xml"))
        }
    }
    @Test fun plain_text_bundle_and_embedded_ebook_are_selected() {
        assertEquals(BookFormat.TXT, ZipBook.unpack(zip("pg1.txt" to "Text book"), temp.newFolder()).format)
        assertEquals(BookFormat.AZW3, ZipBook.unpack(zip("book.kf8" to "kindle"), temp.newFolder()).format)
        assertEquals(BookFormat.EPUB, ZipBook.unpack(zip("book.epub" to "epub"), temp.newFolder()).format)
    }
    @Test fun rejects_escape_paths_and_unsupported_archives() {
        for (path in listOf("../escape.txt", "/absolute.txt", "C:/outside.txt", "nested/../../escape.txt")) {
            assertThrows(IllegalArgumentException::class.java) { ZipBook.unpack(zip(path to "bad"), temp.newFolder()) }
        }
        assertThrows(IllegalArgumentException::class.java) { ZipBook.unpack(zip("image.jpg" to "image"), temp.newFolder()) }
        assertThrows(IllegalArgumentException::class.java) { ZipBook.unpack(zip("a.epub" to "a", "b.epub" to "b"), temp.newFolder()) }
    }
}
