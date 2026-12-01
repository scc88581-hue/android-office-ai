package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipFile
import com.tools123.epubreader.data.document.OfficeWriters

class ConversionDocumentsTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun delimitedRoundTripPreservesQuotesNewlinesAndEmptyCells() {
        val rows=listOf(listOf("name","note",""),listOf("comma,quote\"","two\nlines","=1+1"),listOf("","",""))
        for(separator in listOf(',','\t')) assertEquals(rows,ConversionDocuments.parseDelimited(ConversionDocuments.delimited(rows,separator),separator))
    }
    @Test fun unclosedQuoteRefused() {
        try {ConversionDocuments.parseDelimited("a,\"unfinished",',');fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun spreadsheetUsesLiteralStringsAndPreservesEmptyCells() {
        val file=temp.newFile("table.xlsx");val rows=listOf(listOf("=1+1","","三"),listOf("","last",""))
        OfficeWriters.writeXlsx(file,rows)
        assertEquals(rows,ConversionDocuments.sheetRows(file,1))
        assertEquals("Sheet1",ConversionDocuments.sheets(file).single().first)
        try {ConversionDocuments.sheetRows(file,2);fail()} catch(_:IllegalStateException) {}
    }
    @Test fun markdownRendersHeadingsListsAndTables() {
        val html=ConversionDocuments.markdown("# Title\n\n**Bold**\n\n- One\n- Two\n\n| A | B |\n|---|---|\n| 1 | 2 |")
        assertTrue(html.contains("<h1>Title</h1>"));assertTrue(html.contains("<strong>Bold</strong>"));assertTrue(html.contains("<table>"))
        val md=ConversionDocuments.toMarkdown(html);assertTrue(md.contains("# Title"));assertTrue(md.contains("**Bold**"));assertTrue(md.contains("- One"))
    }
    @Test fun htmlRemovesActiveContentAndFormValues() {
        val result=ConversionDocuments.clean("<h1>Keep</h1><script>alert(1)</script><input value='secret'><iframe src='https://example.org'></iframe><a href='javascript:alert(1)'>Link</a>")
        assertTrue(result.contains("Keep"));assertFalse(result.contains("secret"));assertFalse(result.contains("javascript"));assertFalse(result.contains("script"))
    }
    @Test fun generatedEpubHasStoredMimetypeReadableSpineAndText() {
        val file=temp.newFile("book.epub");ConversionDocuments.writeEpub(file,"<h1>First</h1><p>Hello 世界</p><h2>Next</h2><p>End</p>","Test & Book")
        ZipFile(file).use {zip->assertEquals(0,zip.entries().nextElement().method);assertNotNull(zip.getEntry("nav.xhtml"))}
        val html=ConversionDocuments.epubHtml(file);assertTrue(html.indexOf("First")<html.indexOf("Next"));assertTrue(ConversionDocuments.text(html).contains("Hello 世界"))
    }
    @Test fun wordExportContainsTextAndTableStructure() {
        val file=temp.newFile("word.docx");ConversionDocuments.writeDocx(file,"<h1>Heading</h1><p><b>Bold</b> &amp; text</p><table><tr><td>One</td><td>Two</td></tr></table>")
        ZipFile(file).use {zip->val xml=zip.getInputStream(zip.getEntry("word/document.xml")).reader().readText();assertTrue(xml.contains("<w:tbl>"));assertTrue(xml.contains("<w:b/>"));assertTrue(xml.contains("&amp;"))}
    }
    @Test fun workbookRelationshipsAcceptPackageRootPaths() {
        val file=temp.newFile("absolute.xlsx");OfficeWriters.writeXlsx(file,listOf(listOf("Root path")))
        val parts=ZipFile(file).use {zip->zip.entries().toList().associate {it.name to zip.getInputStream(it).use {it.readBytes()}}}.toMutableMap()
        parts["xl/_rels/workbook.xml.rels"]=parts.getValue("xl/_rels/workbook.xml.rels").toString(Charsets.UTF_8).replace("Target=\"worksheets/","Target=\"/xl/worksheets/").toByteArray()
        java.util.zip.ZipOutputStream(file.outputStream()).use {zip->parts.forEach {(name,data)->zip.putNextEntry(java.util.zip.ZipEntry(name));zip.write(data);zip.closeEntry()}}
        assertEquals("Root path",ConversionDocuments.sheetRows(file,1)[0][0])
    }

    @Test fun operationAliasesStayWithinSupportedDirections() {
        assertEquals(ChatFileOperation.TO_EPUB,ChatFileOperation.resolve("html_to_epub"))
        assertEquals(ChatFileOperation.TEXT_DOCX,ChatFileOperation.resolve("markdown_to_word"))
        assertNull(ChatFileOperation.resolve("delete_file"))
        assertFalse(ChatFileOperation.TEXT_DOCX.supports("photo.png"))
        assertTrue(ChatFileOperation.IMAGE_PNG.supports("photo.webp"))
    }

    @Test fun imagePageSamplingNeverStartsAtZero() {
        assertEquals(1,conversionImageSample(480,640))
        assertEquals(4,conversionImageSample(4000,3000))
        assertTrue(12000/conversionImageSample(12000,2000)<=1600)
    }

}
