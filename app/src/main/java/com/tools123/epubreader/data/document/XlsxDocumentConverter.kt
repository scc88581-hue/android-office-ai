package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.document.office.OfficeZip
import com.tools123.epubreader.data.document.office.XmlElem
import java.io.File
import java.util.zip.ZipFile

internal data class SheetCell(val column: Int, val text: String, val number: Double? = null)

object XlsxDocumentConverter {

    fun convert(source: File): ParsedContent {
        val rows = readRows(source)
        if (rows.isEmpty()) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        return ParsedContent(title = null, author = null, language = null, blocks = listOf(tableBlock(rows)))
    }

    fun readRows(source: File): List<List<String>> {
        val zip = try {
            ZipFile(source)
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_xlsx_unreadable), e)
        }
        try {
            val shared = sharedStrings(zip)
            val sheetName = zip.entries().toList().map { it.name }
                .firstOrNull { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                ?: throw LocalizedException(text(R.string.error_xlsx_unreadable))
            val sheet = OfficeZip.parse(zip, sheetName)
                ?: throw LocalizedException(text(R.string.error_xlsx_unreadable))
            return parseSheet(sheet, shared)
        } finally {
            runCatching { zip.close() }
        }
    }

    internal fun forEachVisibleRow(source: File, visit: (String, Int, List<SheetCell>) -> Unit) {
        ZipFile(source).use { zip ->
            val shared = sharedStrings(zip)
            for ((name, path) in com.tools123.epubreader.data.document.office.XlsxLayout.sheets(zip, visibleOnly = true)) {
                val sheet = OfficeZip.parse(zip, path) ?: continue
                var number = 0
                for (row in sheet.getElementsByTag("row")) {
                    number = row.attr("r").toIntOrNull() ?: (number + 1)
                    var nextColumn = 0
                    val cells = row.getElementsByTag("c").mapNotNull { cell ->
                        val ref = cell.attr("r")
                        val index = if (ref.isBlank()) nextColumn else columnIndex(ref)
                        require(index in 0..16383) { "Invalid spreadsheet column" }
                        nextColumn = index + 1
                        val saved = cellText(cell, shared)
                        val formula = cell.getElementsByTag("f").firstOrNull()?.text().orEmpty()
                        val value = when {
                            formula.isEmpty() -> saved
                            saved.isEmpty() -> "=$formula (no saved result)"
                            else -> "$saved (formula: =$formula)"
                        }
                        val numberValue = if (cell.attr("t") in setOf("", "n")) saved.toDoubleOrNull()?.takeIf { it.isFinite() } else null
                        value.takeIf(String::isNotBlank)?.let { SheetCell(index, it, numberValue) }
                    }
                    if (cells.isNotEmpty()) visit(name, number, cells)
                }
            }
        }
    }

    private fun sharedStrings(zip: ZipFile): List<String> {
        val sst = OfficeZip.parse(zip, "xl/sharedStrings.xml") ?: return emptyList()
        return sst.getElementsByTag("si").map { item ->
            item.getElementsByTag("t").joinToString("") { it.text() }
        }
    }

    private fun parseSheet(sheet: XmlElem, shared: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        for (row in sheet.getElementsByTag("row")) {
            val cells = sortedMapOf<Int, String>()
            for (cell in row.getElementsByTag("c")) {
                val index = columnIndex(cell.attr("r"))
                cells[index] = cellText(cell, shared)
            }
            if (cells.isEmpty()) continue
            val width = cells.keys.maxOrNull() ?: continue
            val values = (0..width).map { cells[it].orEmpty() }
            if (values.any { it.isNotBlank() }) rows += values
        }
        return rows
    }

    private fun cellText(cell: XmlElem, shared: List<String>): String {
        val type = cell.attr("t")
        val raw = cell.getElementsByTag("v").firstOrNull()?.text().orEmpty()
        return when (type) {
            "s" -> shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
            "inlineStr" -> cell.getElementsByTag("t").joinToString("") { it.text() }
            else -> raw
        }
    }

    internal fun columnIndex(reference: String): Int {
        val letters = reference.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return 0
        var index = 0
        for (letter in letters) {
            index = index * 26 + (letter - 'A' + 1)
        }
        return index - 1
    }

    private fun tableBlock(rows: List<List<String>>): SourceBlock {
        val html = buildString {
            append("<table>")
            for (row in rows) {
                append("<tr>")
                for (cell in row) {
                    append("<td>")
                    append(DocumentBlocks.escape(cell))
                    append("</td>")
                }
                append("</tr>")
            }
            append("</table>")
        }
        return DocumentBlocks.paragraph(html)
    }
}
