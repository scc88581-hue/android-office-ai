package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * The created files have to be documents the engines will actually open, so these check the
 * structure each format requires rather than just that bytes were written.
 */
class NewDocumentsTest {

    private fun tempDir(): File = File.createTempFile("new-docs", "").let { it.delete(); it.mkdirs(); it }

    @Test
    fun every_creatable_format_writes_a_file_with_its_own_extension() {
        val dir = tempDir()
        NewDocuments.CREATABLE.forEach { format ->
            val file = File(dir, "untitled.${format.storageExtension}")
            NewDocuments.write(file, format)
            assertTrue("${format}: nothing written", file.length() > 0)
        }
        assertEquals(listOf(BookFormat.PDF), NewDocuments.CREATABLE)
    }

    @Test
    fun pdf_has_a_page_and_a_correct_xref() {
        val file = File(tempDir(), "untitled.pdf")
        NewDocuments.write(file, BookFormat.PDF)
        val text = file.readText(Charsets.US_ASCII)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue("no page", text.contains("/Type /Page "))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        // An xref entry that does not point at its object is what makes a reader reject the file.
        val xref = text.substringAfterLast("startxref").trim().substringBefore("\n").trim().toInt()
        val table = text.substring(xref).lines()
        assertEquals("xref", table[0])
        val offsets = table.dropWhile { !it.endsWith(" f ") }.drop(1).takeWhile { it.endsWith(" n ") }
        assertEquals(4, offsets.size)
        offsets.forEachIndexed { index, entry ->
            val offset = entry.trim().substringBefore(' ').toInt()
            assertTrue(
                "object ${index + 1} at $offset",
                text.startsWith("${index + 1} 0 obj", offset),
            )
        }
    }

    @Test fun pdfOffsetsStayAsciiInArabicLocale() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar"))
            pdf_has_a_page_and_a_correct_xref()
        } finally { java.util.Locale.setDefault(previous) }
    }

    @Test
    fun office_files_are_zips_with_their_main_part() {
        val dir = tempDir()
        val mainPart = mapOf(
            BookFormat.DOCX to "word/document.xml",
            BookFormat.XLSX to "xl/worksheets/sheet1.xml",
            BookFormat.PPTX to "ppt/slides/slide1.xml",
        )
        mainPart.forEach { (format, part) ->
            val file = File(dir, "untitled.${format.storageExtension}")
            NewDocuments.write(file, format)
            ZipFile(file).use { zip ->
                assertTrue("$format: missing [Content_Types].xml", zip.getEntry("[Content_Types].xml") != null)
                assertTrue("$format: missing $part", zip.getEntry(part) != null)
            }
        }
    }

    @Test
    fun pptx_opens_with_one_blank_slide() {
        val file = File(tempDir(), "untitled.pptx")
        NewDocuments.write(file, BookFormat.PPTX)
        ZipFile(file).use { zip ->
            val presentation = zip.getInputStream(zip.getEntry("ppt/presentation.xml")).readBytes().decodeToString()
            assertEquals(1, Regex("<p:sldId ").findAll(presentation).count())
        }
    }
}
