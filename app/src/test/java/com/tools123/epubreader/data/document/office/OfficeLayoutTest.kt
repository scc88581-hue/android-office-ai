package com.tools123.epubreader.data.document.office

import com.tools123.epubreader.data.document.OfficeWriters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeLayoutTest {

    @Test
    fun word_keeps_page_size_table_picture_and_page_break() {
        val file = zip(
            "note.docx",
            mapOf(
                "word/document.xml" to WORD.toByteArray(),
                "word/_rels/document.xml.rels" to REL.toByteArray(),
                "word/media/pic.bin" to byteArrayOf(1, 2, 3, 4),
            ),
        )
        val pages = DocxLayout.read(file)
        assertEquals(400f, pages[0].width, 0.5f)
        assertEquals(600f, pages[0].height, 0.5f)
        val title = pages[0].glyphs().first { it.text == "Title" }
        assertEquals(16f, title.size, 0.1f)
        assertTrue(title.bold)
        assertTrue(title.x > 100f)
        val picture = pages.flatMap { it.marks }.filterIsInstance<OfficePicture>().first()
        assertEquals(100f, picture.width, 0.5f)
        assertEquals(50f, picture.height, 0.5f)
        val a = pages[0].glyphs().first { it.text == "A" }
        val b = pages[0].glyphs().first { it.text == "B" }
        assertTrue(b.x - a.x in 70f..130f)
        assertTrue(pages[0].marks.filterIsInstance<OfficeBox>().any { it.stroke != null })
        assertEquals(listOf("Next"), pages[1].glyphs().map { it.text })
    }

    @Test
    fun word_written_here_keeps_paragraph_order() {
        val file = Files.createTempDirectory("docx").toFile().resolve("note.docx")
        OfficeWriters.writeDocx(file, listOf("Hello", "A & B"))
        val glyphs = DocxLayout.read(file).flatMap { it.glyphs() }
        val hello = glyphs.first { it.text == "Hello" }
        val rest = glyphs.first { it.text == "A & B" }
        assertTrue(rest.baseline > hello.baseline)
    }

    @Test
    fun sheet_keeps_columns_merge_and_style() {
        val file = zip(
            "sheet.xlsx",
            mapOf(
                "xl/workbook.xml" to WORKBOOK.toByteArray(),
                "xl/_rels/workbook.xml.rels" to BOOK_RELS.toByteArray(),
                "xl/worksheets/sheet1.xml" to SHEET.toByteArray(),
                "xl/sharedStrings.xml" to STRINGS.toByteArray(),
                "xl/styles.xml" to STYLES.toByteArray(),
            ),
        )
        val page = XlsxLayout.read(file).first()
        val name = page.glyphs().first { it.text == "Name" }
        val right = page.glyphs().first { it.text == "Right" }
        val merged = page.glyphs().first { it.text == "Merged" }
        assertTrue(name.bold)
        assertEquals(14f, name.size, 0.1f)
        assertEquals(0xFFFF0000.toInt(), name.color)
        assertTrue(name.x > 58f)
        assertTrue(right.x > name.x + 40f)
        assertTrue(merged.baseline > name.baseline + 15f)
        assertTrue(page.marks.filterIsInstance<OfficeBox>().any { it.fill == 0xFFFFFF00.toInt() })
        assertTrue(page.marks.filterIsInstance<OfficeBox>().any { it.width > 140f })
    }

    @Test
    fun slides_keep_shape_and_picture_positions() {
        val file = zip(
            "deck.pptx",
            mapOf(
                "ppt/presentation.xml" to PRESENTATION.toByteArray(),
                "ppt/_rels/presentation.xml.rels" to PRESENTATION_RELS.toByteArray(),
                "ppt/slides/slide1.xml" to SLIDE.toByteArray(),
                "ppt/slides/_rels/slide1.xml.rels" to SLIDE_RELS.toByteArray(),
                "ppt/media/pic.bin" to byteArrayOf(9, 9),
            ),
        )
        val page = PptxLayout.read(file).first()
        assertEquals(960f, page.width, 0.5f)
        assertEquals(540f, page.height, 0.5f)
        val hello = page.glyphs().first { it.text == "Hello" }
        assertEquals(24f, hello.size, 0.1f)
        assertTrue(hello.x in 180f..270f)
        assertTrue(hello.baseline in 90f..140f)
        val picture = page.marks.filterIsInstance<OfficePicture>().first()
        assertEquals(0f, picture.x, 0.5f)
        assertEquals(0f, picture.y, 0.5f)
        assertEquals(100f, picture.width, 0.5f)
    }

    @Test
    fun slides_written_here_keep_the_words() {
        val file = Files.createTempDirectory("pptx").toFile().resolve("deck.pptx")
        OfficeWriters.writePptx(file, listOf("Title line"))
        val pages = PptxLayout.read(file)
        assertEquals(720f, pages[0].width, 0.5f)
        assertEquals(540f, pages[0].height, 0.5f)
        assertEquals("Title line", pages[0].glyphs().first().text)
    }

    private fun OfficePage.glyphs() = marks.filterIsInstance<OfficeGlyphs>()

    private fun zip(name: String, parts: Map<String, ByteArray>): File {
        val file = Files.createTempDirectory("office").toFile().resolve(name)
        ZipOutputStream(file.outputStream()).use { out ->
            for ((entry, bytes) in parts) {
                out.putNextEntry(ZipEntry(entry))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    private companion object {
        val WORD = """
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:jc w:val="center"/></w:pPr>
                  <w:r><w:rPr><w:b/><w:sz w:val="32"/></w:rPr><w:t>Title</w:t></w:r>
                </w:p>
                <w:p><w:r><w:drawing>
                  <wp:inline><wp:extent cx="1270000" cy="635000"/>
                    <a:graphic><a:graphicData><a:blip r:embed="rId1"/></a:graphicData></a:graphic>
                  </wp:inline>
                </w:drawing></w:r></w:p>
                <w:tbl>
                  <w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="2000"/></w:tblGrid>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
                <w:p><w:r><w:br w:type="page"/><w:t>Next</w:t></w:r></w:p>
                <w:sectPr>
                  <w:pgSz w:w="8000" w:h="12000"/>
                  <w:pgMar w:top="400" w:right="400" w:bottom="400" w:left="400"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()

        val REL = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/pic.bin"/>
            </Relationships>
        """.trimIndent()

        val WORKBOOK = """
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()

        val BOOK_RELS = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()

        val STRINGS = """
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <si><t>Name</t></si><si><t>Right</t></si><si><t>Merged</t></si>
            </sst>
        """.trimIndent()

        val STYLES = """
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts>
                <font><sz val="11"/></font>
                <font><b/><sz val="14"/><color rgb="FFFF0000"/></font>
              </fonts>
              <fills>
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="solid"><fgColor rgb="FFFFFF00"/></patternFill></fill>
              </fills>
              <cellXfs>
                <xf fontId="0" fillId="0"/>
                <xf fontId="1" fillId="1"><alignment horizontal="center"/></xf>
              </cellXfs>
            </styleSheet>
        """.trimIndent()

        val SHEET = """
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <cols>
                <col min="1" max="1" width="10" customWidth="1"/>
                <col min="2" max="2" width="20" customWidth="1"/>
              </cols>
              <sheetData>
                <row r="1" ht="30" customHeight="1">
                  <c r="A1" s="1" t="s"><v>0</v></c>
                  <c r="B1" t="s"><v>1</v></c>
                </row>
                <row r="2" ht="20" customHeight="1">
                  <c r="A2" t="s"><v>2</v></c>
                </row>
              </sheetData>
              <mergeCells><mergeCell ref="A2:B2"/></mergeCells>
            </worksheet>
        """.trimIndent()

        val PRESENTATION = """
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()

        val PRESENTATION_RELS = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()

        val SLIDE_RELS = """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/pic.bin"/>
            </Relationships>
        """.trimIndent()

        val SLIDE = """
            <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:cSld><p:spTree>
                <p:pic>
                  <p:blipFill><a:blip r:embed="rId2"/></p:blipFill>
                  <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="1270000" cy="1270000"/></a:xfrm></p:spPr>
                </p:pic>
                <p:sp>
                  <p:spPr><a:xfrm><a:off x="914400" y="914400"/><a:ext cx="4572000" cy="914400"/></a:xfrm></p:spPr>
                  <p:txBody>
                    <a:bodyPr anchor="ctr"/>
                    <a:p><a:pPr algn="ctr"/><a:r><a:rPr sz="2400" b="1"/><a:t>Hello</a:t></a:r></a:p>
                  </p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
    }
}
