package com.tools123.epubreader.data.document.office

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import java.io.File
import kotlin.math.max
import kotlin.math.min

object XlsxLayout {

    fun read(source: File): List<OfficePage> {
        val pages = try {
            OfficeZip.open(source) { zip -> place(zip) }
        } catch (e: LocalizedException) {
            throw e
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_xlsx_unreadable), e)
        }
        if (pages.none { page -> page.marks.any { it is OfficeGlyphs && it.text.isNotBlank() || it is OfficeBox } }) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        return pages
    }

    private fun place(zip: java.util.zip.ZipFile): List<OfficePage> {
        val shared = sharedStrings(zip)
        val look = styles(OfficeZip.text(zip, "xl/styles.xml").orEmpty())
        val sheets = sheets(zip)
        if (sheets.isEmpty()) throw LocalizedException(text(R.string.error_xlsx_unreadable))
        val pages = mutableListOf<OfficePage>()
        for ((name, path) in sheets) {
            val root = OfficeZip.parse(zip, path) ?: continue
            pages += sheet(name, root, shared, look, sheets.size > 1)
        }
        return pages
    }

    internal fun sheets(zip: java.util.zip.ZipFile, visibleOnly: Boolean = false): List<Pair<String, String>> {
        val book = OfficeZip.parse(zip, "xl/workbook.xml")
        val rels = OfficeZip.rels(OfficeZip.text(zip, "xl/_rels/workbook.xml.rels").orEmpty())
        if (book != null) {
            val listed = book.getElementsByTag("sheet")
            val found = listed.mapNotNull { sheet ->
                if (visibleOnly && sheet.attr("state") in setOf("hidden", "veryHidden")) return@mapNotNull null
                val target = rels[sheet.attr("r:id")]?.let { OfficeZip.resolve("xl/workbook.xml", it) } ?: return@mapNotNull null
                sheet.attr("name").ifBlank { "Sheet" } to target
            }
            if (found.isNotEmpty() || visibleOnly && listed.isNotEmpty()) return found
        }
        return zip.entries().toList().map { it.name }
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sorted()
            .map { "Sheet" to it }
    }

    private fun sheet(
        name: String,
        root: XmlElem,
        shared: List<List<Run>>,
        look: Look,
        showName: Boolean,
    ): List<OfficePage> {
        val paper = paper(root)
        val margins = margins(root)
        val defaultWidth = root.getElementsByTag("sheetFormatPr").firstOrNull()
            ?.attr("defaultColWidth")?.toDoubleOrNull() ?: 8.43
        val defaultHeight = root.getElementsByTag("sheetFormatPr").firstOrNull()
            ?.attr("defaultRowHeight")?.toFloatOrNull() ?: 15f
        val colWidths = HashMap<Int, Float>()
        for (col in root.getElementsByTag("col")) {
            val width = OfficeDraw.columnPoints(col.attr("width").toDoubleOrNull() ?: defaultWidth)
            val minCol = (col.attr("min").toIntOrNull() ?: 1) - 1
            val maxCol = (col.attr("max").toIntOrNull() ?: minCol + 1) - 1
            if (col.attr("hidden") == "1") {
                for (index in minCol..maxCol) colWidths[index] = 0f
            } else {
                for (index in minCol..maxCol) colWidths[index] = width
            }
        }
        val merges = root.getElementsByTag("mergeCell").mapNotNull { merge(it.attr("ref")) }
        val rows = mutableListOf<SheetRow>()
        var lastNumber = 0
        for (row in root.getElementsByTag("row")) {
            val number = row.attr("r").toIntOrNull() ?: (lastNumber + 1)
            val gap = number - lastNumber - 1
            if (gap in 1..30) {
                repeat(gap) { rows += SheetRow(defaultHeight, emptyList()) }
            }
            lastNumber = number
            if (row.attr("hidden") == "1") {
                rows += SheetRow(0f, emptyList())
                continue
            }
            val height = row.attr("ht").toFloatOrNull() ?: defaultHeight
            val cells = row.getElementsByTag("c").map { cell ->
                val column = columnIndex(cell.attr("r"))
                val style = look.xfs.getOrNull(cell.attr("s").toIntOrNull() ?: 0) ?: Xf.DEFAULT
                val runs = cellRuns(cell, shared, style)
                SheetCell(column, runs, style, cell.attr("t") !in setOf("s", "inlineStr", "str"))
            }
            rows += SheetRow(height, cells)
        }
        if (rows.isEmpty()) return emptyList()
        val lastCol = max(
            rows.flatMap { it.cells }.maxOfOrNull { it.column } ?: 0,
            merges.maxOfOrNull { it.c2 } ?: 0,
        )
        val widths = (0..lastCol).map { colWidths[it] ?: OfficeDraw.columnPoints(defaultWidth) }
        val contentW = paper.width - margins.left - margins.right
        val contentH = paper.height - margins.top - margins.bottom - if (showName) 16f else 0f
        val tableW = widths.sum()
        var scale = if (tableW > contentW && tableW > 0f) contentW / tableW else 1f
        val fitHeight = root.getElementsByTag("pageSetUpPr").firstOrNull()?.attr("fitToPage") == "1" &&
            (root.getElementsByTag("pageSetup").firstOrNull()?.attr("fitToHeight")?.toIntOrNull() ?: 0) == 1
        val tableH = rows.sumOf { it.height.toDouble() }.toFloat()
        if (fitHeight && tableH > 0f && tableH * scale > contentH) scale = min(scale, contentH / tableH)
        val scaledW = widths.map { it * scale }
        val title = if (showName) 16f else 0f
        val pages = mutableListOf<OfficePage>()
        val marks = mutableListOf<OfficeMark>()
        var y = margins.top + title
        fun flush() {
            if (showName && marks.none { it is OfficeGlyphs && it.text == name }) {
                marks.add(
                    0,
                    OfficeGlyphs(name, margins.left, margins.top + 11f, 11f, bold = true),
                )
            }
            pages += OfficePage(paper.width, paper.height, marks.toList())
            marks.clear()
            y = margins.top + title
        }
        rows.forEachIndexed { rowIndex, row ->
            val height = row.height * scale
            if (height > 0f && y > margins.top + title + 0.5f && y + height > paper.height - margins.bottom) flush()
            var x = margins.left
            val rowCells = row.cells.associateBy { it.column }
            var column = 0
            while (column <= lastCol) {
                val merge = merges.firstOrNull { rowIndex in it.r1..it.r2 && column in it.c1..it.c2 }
                val span = if (merge != null && merge.r1 == rowIndex && merge.c1 == column) merge.c2 - merge.c1 + 1 else 1
                val rowSpan = if (merge != null && merge.r1 == rowIndex && merge.c1 == column) merge.r2 - merge.r1 + 1 else 1
                val width = (0 until span).sumOf { scaledW.getOrElse(column + it) { 0f }.toDouble() }.toFloat()
                val boxHeight = (0 until rowSpan).sumOf { rows.getOrElse(rowIndex + it) { row }.height.toDouble() }.toFloat() * scale
                val covered = merge != null && !(merge.r1 == rowIndex && merge.c1 == column)
                if (!covered && width > 0f && boxHeight > 0f) {
                    val cell = rowCells[column]
                    val fill = cell?.style?.fill
                    marks += OfficeBox(x, y, width, boxHeight, fill = fill, stroke = OfficeDraw.GRID)
                    if (cell != null) {
                        paint(cell, x, y, width, boxHeight, scale, marks)
                    }
                }
                x += if (covered) scaledW.getOrElse(column) { 0f } else width
                column += if (covered) 1 else span
            }
            y += height
        }
        if (marks.isNotEmpty() || pages.isEmpty()) flush()
        return pages
    }

    private fun paint(cell: SheetCell, x: Float, y: Float, width: Float, height: Float, scale: Float, marks: MutableList<OfficeMark>) {
        val pad = 3f
        val size = (cell.runs.firstOrNull()?.size ?: cell.style.size) * scale
        val inner = max(8f, width - pad * 2)
        val lines = wrap(cell.runs, inner, scale)
        val lineHeight = size * 1.2f
        val block = lines.size * lineHeight
        var cursor = when (cell.style.valign) {
            "center" -> y + (height - block) / 2f
            "bottom" -> y + height - pad - block
            else -> y + pad
        }
        for (line in lines) {
            val lineWidth = line.sumOf { OfficeDraw.width(it.text, it.size * scale).toDouble() }.toFloat()
            var glyphX = when (cell.style.align) {
                "center" -> x + (width - lineWidth) / 2f
                "right" -> x + width - pad - lineWidth
                else -> if (cell.number && cell.style.align.isEmpty()) x + width - pad - lineWidth else x + pad
            }
            val baseline = cursor + size * 0.8f
            for (run in line) {
                if (run.text.isNotEmpty()) {
                    marks += OfficeGlyphs(
                        text = run.text,
                        x = glyphX,
                        baseline = baseline,
                        size = run.size * scale,
                        bold = run.bold,
                        italic = run.italic,
                        color = run.color,
                        clipLeft = x,
                        clipTop = y,
                        clipRight = x + width,
                        clipBottom = y + height,
                    )
                }
                glyphX += OfficeDraw.width(run.text, run.size * scale)
            }
            cursor += lineHeight
        }
    }

    private fun wrap(runs: List<Run>, maxWidth: Float, scale: Float): List<List<Run>> {
        val lines = mutableListOf<List<Run>>()
        var line = mutableListOf<Run>()
        var width = 0f
        fun flush() {
            if (line.isNotEmpty()) lines += line
            line = mutableListOf()
            width = 0f
        }
        for (run in runs) {
            var rest = run.text
            while (rest.isNotEmpty()) {
                var take = 0
                var pieceWidth = 0f
                for (index in rest.indices) {
                    val next = OfficeDraw.width(rest.substring(0, index + 1), run.size * scale)
                    val breakable = rest[index].isWhitespace() || OfficeDraw.wide(rest[index]) || index == rest.lastIndex
                    if (width + next > maxWidth && take > 0) break
                    if (breakable || take == 0) {
                        take = index + 1
                        pieceWidth = next
                    }
                    if (width + next > maxWidth) break
                }
                if (take == 0) break
                line += run.copy(text = rest.take(take))
                width += pieceWidth
                rest = rest.substring(take).trimStart()
                if (rest.isNotEmpty()) flush()
            }
        }
        flush()
        return lines
    }

    private fun cellRuns(cell: XmlElem, shared: List<List<Run>>, style: Xf): List<Run> {
        val type = cell.attr("t")
        val base = Run("", style.bold, style.italic, style.size, style.color)
        return when (type) {
            "s" -> shared.getOrNull(cell.kid("v")?.wholeText()?.trim()?.toIntOrNull() ?: -1).orEmpty()
                .map { it.over(base) }
            "inlineStr" -> {
                val runs = cell.getElementsByTag("r")
                if (runs.isEmpty()) listOf(base.copy(text = cell.getElementsByTag("t").joinToString("") { it.wholeText() }))
                else runs.map { rich(it, base) }
            }
            else -> listOf(base.copy(text = cell.kid("v")?.wholeText()?.trim().orEmpty()))
        }.filter { it.text.isNotEmpty() }
    }

    private fun rich(run: XmlElem, base: Run): Run {
        val props = run.kid("rPr")
        val size = props?.kid("sz")?.attr("val")?.toFloatOrNull() ?: base.size
        val color = OfficeDraw.rgb(props?.kid("color")?.attr("rgb")) ?: base.color
        return Run(
            text = run.getElementsByTag("t").joinToString("") { it.wholeText() },
            bold = props?.kid("b") != null || base.bold,
            italic = props?.kid("i") != null || base.italic,
            size = size,
            color = color,
            own = true,
        )
    }

    private fun sharedStrings(zip: java.util.zip.ZipFile): List<List<Run>> {
        val root = OfficeZip.parse(zip, "xl/sharedStrings.xml") ?: return emptyList()
        return root.getElementsByTag("si").map { item ->
            val runs = item.kids("r")
            if (runs.isEmpty()) {
                listOf(Run(item.getElementsByTag("t").joinToString("") { it.wholeText() }, false, false, 11f, OfficeDraw.BLACK))
            } else {
                runs.map { rich(it, Run("", false, false, 11f, OfficeDraw.BLACK)) }
            }
        }
    }

    private fun styles(xml: String): Look {
        if (xml.isBlank()) return Look(listOf(Xf.DEFAULT), emptyList())
        val root = OfficeZip.xml(xml)
        val fonts = root.getElementsByTag("font").map { font ->
            val size = font.kid("sz")?.attr("val")?.toFloatOrNull() ?: 11f
            val color = OfficeDraw.rgb(font.kid("color")?.attr("rgb")) ?: OfficeDraw.BLACK
            FontFace(size, font.kid("b") != null, font.kid("i") != null, color)
        }
        val fills = root.getElementsByTag("fill").map { fill ->
            val pattern = fill.kid("patternFill")
            val type = pattern?.attr("patternType").orEmpty()
            if (type != "solid") null else OfficeDraw.rgb(pattern?.kid("fgColor")?.attr("rgb"))
        }
        val xfs = root.getElementsByTag("cellXfs").firstOrNull()?.kids("xf").orEmpty().map { xf ->
            val font = fonts.getOrNull(xf.attr("fontId").toIntOrNull() ?: 0) ?: FontFace(11f, false, false, OfficeDraw.BLACK)
            val fill = fills.getOrNull(xf.attr("fillId").toIntOrNull() ?: 0)
            val align = xf.kid("alignment")
            Xf(font.bold, font.italic, font.size, font.color, fill, align?.attr("horizontal").orEmpty(), align?.attr("vertical").orEmpty())
        }
        return Look(xfs.ifEmpty { listOf(Xf.DEFAULT) }, fonts)
    }

    private fun paper(root: XmlElem): Paper {
        val setup = root.getElementsByTag("pageSetup").firstOrNull()
        val code = setup?.attr("paperSize")?.toIntOrNull() ?: 9
        var (width, height) = when (code) {
            1 -> 612f to 792f
            8 -> 842f to 1191f
            11 -> 420f to 595f
            else -> 595f to 842f
        }
        if (setup?.attr("orientation") == "landscape") {
            val swap = width
            width = height
            height = swap
        }
        return Paper(width, height)
    }

    private fun margins(root: XmlElem): Edges {
        val node = root.getElementsByTag("pageMargins").firstOrNull()
        fun inch(name: String, fallback: Float) = (node?.attr(name)?.toFloatOrNull() ?: fallback) * 72f
        return Edges(inch("left", 0.7f), inch("right", 0.7f), inch("top", 0.75f), inch("bottom", 0.75f))
    }

    private fun merge(ref: String): Merge? {
        val parts = ref.split(':')
        if (parts.size != 2) return null
        val start = cellRef(parts[0]) ?: return null
        val end = cellRef(parts[1]) ?: return null
        return Merge(min(start.first, end.first), min(start.second, end.second), max(start.first, end.first), max(start.second, end.second))
    }

    private fun cellRef(ref: String): Pair<Int, Int>? {
        val letters = ref.takeWhile { it.isLetter() }
        val number = ref.dropWhile { it.isLetter() }.toIntOrNull() ?: return null
        if (letters.isEmpty()) return null
        return columnIndex(letters) to number - 1
    }

    private fun columnIndex(reference: String): Int {
        val letters = reference.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return 0
        var index = 0
        for (letter in letters) index = index * 26 + (letter - 'A' + 1)
        return index - 1
    }

    private data class Paper(val width: Float, val height: Float)
    private data class Edges(val left: Float, val right: Float, val top: Float, val bottom: Float)
    private data class SheetRow(val height: Float, val cells: List<SheetCell>)
    private data class SheetCell(val column: Int, val runs: List<Run>, val style: Xf, val number: Boolean)
    private data class Merge(val c1: Int, val r1: Int, val c2: Int, val r2: Int)
    private data class Run(
        val text: String,
        val bold: Boolean,
        val italic: Boolean,
        val size: Float,
        val color: Int,
        val own: Boolean = false,
    ) {
        fun over(base: Run): Run = if (own) {
            copy(bold = bold || base.bold, italic = italic || base.italic)
        } else {
            copy(bold = base.bold, italic = base.italic, size = base.size, color = base.color)
        }
    }
    private data class FontFace(val size: Float, val bold: Boolean, val italic: Boolean, val color: Int)
    private data class Xf(val bold: Boolean, val italic: Boolean, val size: Float, val color: Int, val fill: Int?, val align: String, val valign: String) {
        companion object {
            val DEFAULT = Xf(false, false, 11f, OfficeDraw.BLACK, null, "", "")
        }
    }
    private data class Look(val xfs: List<Xf>, val fonts: List<FontFace>)
}
