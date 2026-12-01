package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class OfficeRoundTripTest {

    @Test
    fun docx_keeps_the_paragraphs() {
        val dir = Files.createTempDirectory("docx").toFile()
        val file = dir.resolve("note.docx")
        OfficeWriters.writeDocx(file, listOf("Hello", "A & B"))
        val back = OfficeWriters.plainFromBlocks(
            DocxDocumentConverter.convert(file, dir.resolve("out")).blocks,
        )
        assertEquals("Hello\nA & B", back)
    }

    @Test
    fun xlsx_keeps_the_cells() {
        val file = Files.createTempDirectory("xlsx").toFile().resolve("sheet.xlsx")
        val rows = listOf(listOf("Name", "A & B"), listOf("2", "ok"))
        OfficeWriters.writeXlsx(file, rows)
        assertEquals(rows, XlsxDocumentConverter.readRows(file))
    }

    @Test
    fun pptx_keeps_each_slide() {
        val file = Files.createTempDirectory("pptx").toFile().resolve("deck.pptx")
        OfficeWriters.writePptx(file, listOf("Title line", "Second\nslide"))
        assertEquals(listOf("Title line", "Second\nslide"), PptxDocumentConverter.readSlides(file))
    }

    @Test
    fun pptx_keeps_slide_order_past_ten() {
        val file = Files.createTempDirectory("pptx").toFile().resolve("deck.pptx")
        val slides = (1..12).map { "slide $it" }
        OfficeWriters.writePptx(file, slides)
        assertEquals(slides, PptxDocumentConverter.readSlides(file))
    }
}
