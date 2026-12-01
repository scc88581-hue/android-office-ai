package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.document.BookFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FileTypeSvgTest {

    @Test
    fun each_shipped_icon_matches_its_format() {
        assertEquals("file-icons/file_type_pptx.svg", FileTypeSvg.asset(BookFormat.PPTX))
        assertEquals("file-icons/file_type_docx.svg", FileTypeSvg.asset(BookFormat.DOCX))
        assertEquals("file-icons/file_type_xlsx.svg", FileTypeSvg.asset(BookFormat.XLSX))
        assertEquals("file-icons/file_type_epub.svg", FileTypeSvg.asset(BookFormat.EPUB))
        assertEquals("file-icons/file_type_html.svg", FileTypeSvg.asset(BookFormat.HTML))
        assertEquals("file-icons/file_type_txt.svg", FileTypeSvg.asset(BookFormat.TXT))
        assertEquals("file-icons/file_type_pdf.svg", FileTypeSvg.asset(BookFormat.PDF))
        assertEquals("file-icons/file_type_markdown.svg", FileTypeSvg.asset(BookFormat.MARKDOWN))
        assertNull(FileTypeSvg.asset(BookFormat.JSON))
    }

    @Test
    fun pptx_and_pdf_assets_keep_their_paths_and_labels() {
        val pptx = FileTypeSvg.parse(File("src/main/assets/file-icons/file_type_pptx.svg").readText())
        assertEquals(3, pptx.paths.size)
        assertEquals("PPTX", pptx.labels.single().text)
        assertTrue(pptx.labels.single().middle)
        val pdf = FileTypeSvg.parse(File("src/main/assets/file-icons/file_type_pdf.svg").readText())
        assertEquals(4, pdf.paths.size)
        assertTrue(pdf.labels.isEmpty())
        assertTrue(pdf.paths.all { it.data.isNotBlank() })
    }

    /**
     * Markdown carries its mark as paths instead of a text label, on the same 1024 frame as
     * the rest of the set, so a row costs the same silhouette whatever the file type.
     */
    @Test
    fun markdown_mark_is_paths_not_text() {
        val picture = FileTypeSvg.parse(File("src/main/assets/file-icons/file_type_markdown.svg").readText())
        assertEquals(1024f, picture.width, 0f)
        assertEquals(1024f, picture.height, 0f)
        assertTrue(picture.labels.isEmpty())
        assertTrue(picture.paths.size >= 3)
        assertTrue(picture.paths.all { it.data.isNotBlank() })
    }
}
