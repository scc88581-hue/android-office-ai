package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.DocxDocumentConverter
import com.tools123.epubreader.data.document.OfficeWriters
import com.tools123.epubreader.data.document.PptxDocumentConverter
import com.tools123.epubreader.data.document.XlsxDocumentConverter
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import com.tools123.epubreader.data.document.SheetCell
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfficeAiToolsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun archive(name: String, vararg parts: Pair<String, String>): File =
        folder.newFile(name).also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((part, xml) in parts) {
                    zip.putNextEntry(ZipEntry(part))
                    zip.write(xml.toByteArray())
                    zip.closeEntry()
                }
            }
        }

    @Test fun sheetRangeUsesCoordinatesAndSavedValuesEvenWithSparseOrHiddenSheets() {
        val file = archive("budget.xlsx",
            "xl/workbook.xml" to """<workbook xmlns:r="r"><sheets><sheet name="Budget" r:id="a"/><sheet name="Private" state="hidden" r:id="b"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="a" Target="worksheets/sheet1.xml"/><Relationship Id="b" Target="worksheets/sheet2.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row r="6"><c r="A6" t="inlineStr"><is><t>foo | C6: fake</t></is></c><c r="C6"><f>1+2</f><v>3</v></c><c><f>5+2</f></c></row></sheetData></worksheet>""",
            "xl/worksheets/sheet2.xml" to """<worksheet><sheetData><row r="1"><c r="A1"><v>999</v></c></row></sheetData></worksheet>""")
        val doc = DocumentPassages(buildList {
            XlsxDocumentConverter.forEachVisibleRow(file) { name, row, cells -> add(spreadsheetRow(name, row, cells)) }
        })
        assertTrue(doc.columnExtremes("Budget","C:C").text.contains("Budget!C6 = 3.0"))
        assertTrue(doc.columnExtremes("Budget","D:D").ids.isEmpty())
        val range = doc.sheetRange("budget", "C6:D6", 0)
        assertEquals(listOf(1), range.direct)
        assertTrue(range.text.contains("C6: 3 (formula: =1+2)"))
        assertTrue(range.text.contains("D6: =5+2 (no saved result)"))
        assertFalse(range.text.contains("fake"))
        assertTrue(doc.sheetRange("Private","A1",0).ids.isEmpty())
        assertTrue(doc.sheetRange("Budget","XFE1",0).ids.isEmpty())
    }

    @Test fun boundedRangesHaveResumableCursors() {
        val doc = DocumentPassages((1..40).map { spreadsheetRow("Sheet", it, listOf(SheetCell(0,"row $it"))) })
        val first = doc.sheetRange("Sheet","A1:A40",0)
        assertTrue(first.text.contains("after=32"))
        assertEquals((33..40).toList(),doc.sheetRange("Sheet","A1:A40",32).ids)
    }

    @Test fun notesFollowRelationshipsAndSkipPageNumbers() {
        val file = archive("talk.pptx",
            "ppt/slides/slide2.xml" to """<p:sld xmlns:p="p" xmlns:a="a"><a:p><a:r><a:t>Part </a:t></a:r><a:r><a:t>two</a:t></a:r></a:p></p:sld>""",
            "ppt/slides/_rels/slide2.xml.rels" to """<Relationships><Relationship Type="test/notesSlide" Target="../notesSlides/notesSlide47.xml"/></Relationships>""",
            "ppt/notesSlides/notesSlide47.xml" to """<p:notes xmlns:p="p" xmlns:a="a"><p:sp><p:ph type="body"/><a:p><a:t>讲者备注</a:t></a:p></p:sp><p:sp><p:ph type="sldNum"/><a:p><a:t>99</a:t></a:p></p:sp></p:notes>""")
        val found = mutableListOf<Triple<Int, Boolean, String>>()
        PptxDocumentConverter.visitSlideText(file) { page, notes, text -> found += Triple(page, notes, text) }
        assertEquals(listOf(Triple(1,false,"Part two"),Triple(1,true,"讲者备注")),found)
    }

    @Test fun realWordCoverRoundTripsAndHasPageBreak() {
        val doc = folder.newFile("report.docx")
        OfficeWriters.writeDocx(doc, listOf("Findings"), "预算 <A&B>")
        val blocks = DocxDocumentConverter.convert(doc,folder.root, includeImages = false).blocks
        assertEquals("预算 <A&B>\nFindings", OfficeWriters.plainFromBlocks(blocks))
        ZipFile(doc).use { assertTrue(it.getInputStream(it.getEntry("word/document.xml")).bufferedReader().readText().contains("w:type=\"page\"")) }
    }
}
