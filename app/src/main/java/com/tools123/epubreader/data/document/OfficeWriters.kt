package com.tools123.epubreader.data.document

import org.jsoup.Jsoup
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object OfficeWriters {

    fun writeDocx(target: File, paragraphs: List<String>, coverTitle: String? = null) {
        val body = paragraphs.joinToString("") { paragraph ->
            "<w:p><w:r><w:t xml:space=\"preserve\">${xml(paragraph)}</w:t></w:r></w:p>"
        }
        val cover = coverTitle?.let {
            require(it.isNotBlank() && it.length <= 160 && it.none(Char::isISOControl)) { "Invalid report title" }
            """<w:p><w:pPr><w:spacing w:before="2400" w:after="360"/><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="52"/></w:rPr><w:t>${xml(it)}</w:t></w:r></w:p><w:p><w:r><w:br w:type="page"/></w:r></w:p>"""
        }.orEmpty()
        val document = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>$cover$body<w:sectPr/></w:body>
            </w:document>
        """.trimIndent()
        zip(
            target,
            mapOf(
                "[Content_Types].xml" to contentTypes(
                    override("/word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
                ),
                "_rels/.rels" to rels(
                    rel("rId1", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "word/document.xml"),
                ),
                "word/document.xml" to document,
                "word/_rels/document.xml.rels" to rels(),
            ),
        )
    }

    fun writeXlsx(target: File, rows: List<List<String>>) {
        val strings = rows.flatten()
        val shared = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${strings.size}" uniqueCount="${strings.size}">""")
            for (value in strings) {
                append("<si><t xml:space=\"preserve\">")
                append(xml(value))
                append("</t></si>")
            }
            append("</sst>")
        }
        var index = 0
        val sheetRows = rows.mapIndexed { rowIndex, row ->
            val cells = row.mapIndexed { column, _ ->
                val ref = "${columnName(column)}${rowIndex + 1}"
                val cell = """<c r="$ref" t="s"><v>$index</v></c>"""
                index += 1
                cell
            }.joinToString("")
            """<row r="${rowIndex + 1}">$cells</row>"""
        }.joinToString("")
        val sheet = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>$sheetRows</sheetData>
            </worksheet>
        """.trimIndent()
        zip(
            target,
            mapOf(
                "[Content_Types].xml" to contentTypes(
                    override("/xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"),
                    override("/xl/worksheets/sheet1.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"),
                    override("/xl/sharedStrings.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"),
                    override("/xl/styles.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"),
                ),
                "_rels/.rels" to rels(
                    rel("rId1", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "xl/workbook.xml"),
                ),
                "xl/workbook.xml" to """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>
                """.trimIndent(),
                "xl/_rels/workbook.xml.rels" to rels(
                    rel("rId1", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet", "worksheets/sheet1.xml"),
                    rel("rId2", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings", "sharedStrings.xml"),
                    rel("rId3", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles", "styles.xml"),
                ),
                "xl/worksheets/sheet1.xml" to sheet,
                "xl/sharedStrings.xml" to shared,
                "xl/styles.xml" to """
                    <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                      <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
                      <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                      <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                      <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
                      <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                    </styleSheet>
                """.trimIndent(),
            ),
        )
    }

    fun writePptx(target: File, slides: List<String>) {
        val pages = if (slides.isEmpty()) listOf("") else slides
        val parts = linkedMapOf<String, String>()
        val overrides = mutableListOf(
            override("/ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"),
        )
        val slideRels = mutableListOf<String>()
        pages.forEachIndexed { index, text ->
            val name = "ppt/slides/slide${index + 1}.xml"
            overrides += override("/$name", "application/vnd.openxmlformats-officedocument.presentationml.slide+xml")
            slideRels += rel(
                "rId${index + 1}",
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide",
                "slides/slide${index + 1}.xml",
            )
            parts[name] = slideXml(text)
        }
        val slideIds = pages.indices.joinToString("") { index ->
            """<p:sldId id="${256 + index}" r:id="rId${index + 1}"/>"""
        }
        parts["[Content_Types].xml"] = contentTypes(*overrides.toTypedArray())
        parts["_rels/.rels"] = rels(
            rel("rId1", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "ppt/presentation.xml"),
        )
        parts["ppt/presentation.xml"] = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst>$slideIds</p:sldIdLst>
              <p:sldSz cx="9144000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        parts["ppt/_rels/presentation.xml.rels"] = rels(*slideRels.toTypedArray())
        zip(target, parts)
    }

    fun docxParagraphs(text: String): List<String> =
        text.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.toList()

    fun xlsxRows(text: String): List<List<String>> =
        text.lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
            .map { line -> line.split('\t') }
            .toList()

    fun pptxSlides(text: String): List<String> =
        text.split(Regex("""(?m)^---\s*$""")).map { it.trim() }.filter { it.isNotEmpty() }

    fun plainFromBlocks(blocks: List<SourceBlock>): String =
        blocks.joinToString("\n") { block ->
            val words = Jsoup.parse(block.html).text().trim()
            words.ifBlank { block.headingText.trim() }
        }.trim()

    private fun slideXml(text: String): String {
        val paragraphs = text.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.joinToString("") { line ->
            "<a:p><a:r><a:t>${xml(line)}</a:t></a:r></a:p>"
        }.ifBlank { "<a:p/>" }
        return """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld><p:spTree>
                <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                <p:grpSpPr/>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="Text"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                  <p:spPr/>
                  <p:txBody><a:bodyPr/><a:lstStyle/>$paragraphs</p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
    }

    private fun columnName(index: Int): String {
        var n = index + 1
        val letters = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            letters.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return letters.reverse().toString()
    }

    private fun xml(value: String): String = buildString(value.length) {
        for (character in value) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(character)
            }
        }
    }

    private fun contentTypes(vararg overrides: String): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  ${overrides.joinToString("\n  ")}
</Types>
"""

    private fun override(part: String, type: String): String =
        """<Override PartName="$part" ContentType="$type"/>"""

    private fun rels(vararg items: String): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  ${items.joinToString("\n  ")}
</Relationships>
"""

    private fun rel(id: String, type: String, target: String): String =
        """<Relationship Id="$id" Type="$type" Target="$target"/>"""

    private fun zip(target: File, parts: Map<String, String>) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream()).use { zip ->
            for ((name, body) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
