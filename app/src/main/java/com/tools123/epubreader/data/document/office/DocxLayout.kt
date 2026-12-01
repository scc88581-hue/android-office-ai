package com.tools123.epubreader.data.document.office

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import java.io.File
import kotlin.math.max
import kotlin.math.min

object DocxLayout {

    private val HEADING = Regex("^(?:heading|h|title)\\s*(\\d*)$", RegexOption.IGNORE_CASE)

    fun read(source: File): List<OfficePage> {
        val pages = try {
            OfficeZip.open(source) { zip ->
                val document = OfficeZip.parse(zip, "word/document.xml")
                    ?: throw LocalizedException(text(R.string.error_docx_no_document))
                val rels = OfficeZip.rels(OfficeZip.text(zip, "word/_rels/document.xml.rels").orEmpty())
                val styles = styles(OfficeZip.text(zip, "word/styles.xml").orEmpty())
                val numbering = numbering(OfficeZip.text(zip, "word/numbering.xml").orEmpty())
                place(zip, rels, document, styles, numbering)
            }
        } catch (e: LocalizedException) {
            throw e
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_docx_unreadable), e)
        }
        if (!pages.hasContent()) throw LocalizedException(text(R.string.error_document_empty, source.name))
        return pages
    }

    private fun place(
        zip: java.util.zip.ZipFile,
        rels: Map<String, String>,
        root: XmlElem,
        styles: Styles,
        numbering: Numbering,
    ): List<OfficePage> {
        val body = root.getElementsByTag("w:body").first()
            ?: throw LocalizedException(text(R.string.error_docx_no_document))
        val sects = body.getElementsByTag("w:sectPr")
        val flow = Flow(parseSect(sects.firstOrNull(), rels))
        flow.prepareChrome(zip, rels)
        walk(body, flow, zip, rels, styles, numbering, sects)
        return flow.finish()
    }

    private fun walk(
        parent: XmlElem,
        flow: Flow,
        zip: java.util.zip.ZipFile,
        rels: Map<String, String>,
        styles: Styles,
        numbering: Numbering,
        sects: List<XmlElem>,
    ) {
        for (child in parent.children()) {
            when (child.tagName()) {
                "w:p" -> {
                    flow.paragraph(child, styles, numbering, zip, rels)
                    flow.advanceSect(child, sects, rels, zip)
                }
                "w:tbl" -> {
                    flow.table(child, styles, numbering, zip, rels)
                    flow.advanceSect(child, sects, rels, zip)
                }
                "w:sectPr" -> flow.advanceSect(child, sects, rels, zip)
                "mc:AlternateContent" -> {
                    val pick = child.kid("mc:Choice") ?: child.kid("mc:Fallback")
                    if (pick != null) walk(pick, flow, zip, rels, styles, numbering, sects)
                }
                else -> if (child.children().isNotEmpty()) walk(child, flow, zip, rels, styles, numbering, sects)
            }
        }
    }

    private class Flow(var setup: Setup) {
        private val built = mutableListOf<OfficePage>()
        private val marks = mutableListOf<OfficeMark>()
        private var header = emptyList<OfficeMark>()
        private var footer = emptyList<OfficeMark>()
        private var y = setup.top
        private var sectIndex = 0

        fun prepareChrome(zip: java.util.zip.ZipFile, rels: Map<String, String>) {
            header = chrome(zip, setup.headerPart, setup.header, setup.top - 4f)
            footer = chrome(zip, setup.footerPart, setup.height - setup.footer - 14f, setup.height - 4f)
        }

        fun advanceSect(host: XmlElem, sects: List<XmlElem>, rels: Map<String, String>, zip: java.util.zip.ZipFile) {
            val found = host.getElementsByTag("w:sectPr")
            if (found.isEmpty()) return
            sectIndex += found.size
            val next = sects.getOrNull(sectIndex) ?: return
            breakPage()
            setup = parseSect(next, rels)
            prepareChrome(zip, rels)
            y = setup.top
        }

        fun finish(): List<OfficePage> {
            if (marks.isNotEmpty() || built.isEmpty()) emit()
            return built
        }

        fun paragraph(element: XmlElem, styles: Styles, numbering: Numbering, zip: java.util.zip.ZipFile, rels: Map<String, String>) {
            val para = styles.paragraph(element)
            if (para.breakBefore) breakPage()
            val chunks = mutableListOf<Chunk>()
            val absolutes = mutableListOf<Absolute>()
            collect(element, para.face, chunks, absolutes, zip, rels)
            for (box in absolutes) paintAbsolute(box, styles, numbering, zip, rels)
            val prefix = numbering.prefix(element)
            if (prefix != null) chunks.add(0, Chunk.Text(prefix, para.face))
            if (chunks.isEmpty()) {
                if (y > setup.top) y += para.face.size * para.lineMul
                return
            }
            if (y > setup.top + 0.5f) y += para.before
            var first = true
            var line = mutableListOf<Chunk.Text>()
            var pictures = mutableListOf<Chunk.Image>()
            var width = 0f
            fun maxWidth(): Float {
                val indent = para.left + if (first) para.first - para.hanging else 0f
                return max(24f, setup.width - setup.left - setup.right - para.right - indent)
            }
            fun origin(): Float {
                val indent = para.left + if (first) para.first - para.hanging else 0f
                return setup.left + indent
            }
            fun flush() {
                if (line.isEmpty() && pictures.isEmpty()) return
                val size = (line.maxOfOrNull { it.face.size } ?: para.face.size)
                val lineHeight = para.lineExact ?: size * para.lineMul
                ensure(lineHeight)
                var x = when (para.align) {
                    Align.CENTER -> origin() + (maxWidth() - width) / 2f
                    Align.RIGHT -> origin() + maxWidth() - width
                    else -> origin()
                }
                val baseline = y + size * 0.8f
                val group = StringBuilder()
                var groupFace = line.firstOrNull()?.face
                var groupX = x
                fun emitGroup() {
                    val face = groupFace ?: return
                    if (group.isNotEmpty()) {
                        marks += OfficeGlyphs(group.toString(), groupX, baseline, face.size, face.bold, face.italic, face.color)
                    }
                    group.clear()
                }
                for (seg in line) {
                    if (group.isNotEmpty() && seg.face != groupFace) {
                        emitGroup()
                        groupFace = seg.face
                        groupX = x
                    }
                    if (group.isEmpty()) groupX = x
                    group.append(seg.text)
                    x += seg.width
                }
                emitGroup()
                y += lineHeight
                for (picture in pictures) {
                    ensure(picture.height)
                    marks += OfficePicture(origin(), y, picture.width, picture.height, picture.bytes)
                    y += picture.height
                }
                line = mutableListOf()
                pictures = mutableListOf()
                width = 0f
                first = false
            }
            for (chunk in chunks) {
                when (chunk) {
                    is Chunk.PageBreak -> {
                        flush()
                        breakPage()
                    }
                    is Chunk.LineBreak -> flush()
                    is Chunk.Image -> {
                        flush()
                        ensure(chunk.height)
                        marks += OfficePicture(origin(), y, chunk.width, chunk.height, chunk.bytes)
                        y += chunk.height
                        first = false
                    }
                    is Chunk.Text -> {
                        for (token in tokens(chunk.text)) {
                            val tokenWidth = OfficeDraw.width(token, chunk.face.size)
                            if (width > 0f && width + tokenWidth > maxWidth() && token != " ") {
                                flush()
                            }
                            if (tokenWidth > maxWidth() && token.length > 1) {
                                var rest = token
                                while (rest.isNotEmpty()) {
                                    var take = 1
                                    while (take < rest.length && width + OfficeDraw.width(rest.take(take + 1), chunk.face.size) <= maxWidth()) {
                                        take += 1
                                    }
                                    val piece = rest.take(take)
                                    val pieceWidth = OfficeDraw.width(piece, chunk.face.size)
                                    line += Chunk.Text(piece, chunk.face, pieceWidth)
                                    width += pieceWidth
                                    rest = rest.substring(take)
                                    if (rest.isNotEmpty()) flush()
                                }
                            } else {
                                line += Chunk.Text(token, chunk.face, tokenWidth)
                                width += tokenWidth
                            }
                        }
                    }
                }
            }
            flush()
            y += para.after
        }

        fun table(table: XmlElem, styles: Styles, numbering: Numbering, zip: java.util.zip.ZipFile, rels: Map<String, String>) {
            val rows = rowsOf(table)
            if (rows.isEmpty()) return
            val grid = mutableListOf<Cell>()
            val covered = HashSet<Pair<Int, Int>>()
            rows.forEachIndexed { rowIndex, row ->
                var column = 0
                for (cellEl in cellsOf(row)) {
                    while (covered.contains(rowIndex to column)) column += 1
                    val pr = cellEl.kid("w:tcPr")
                    val span = pr?.kid("w:gridSpan")?.attrAny("w:val", "val")?.toIntOrNull() ?: 1
                    val merge = pr?.kid("w:vMerge")?.attrAny("w:val", "val").orEmpty()
                    if (merge == "continue" || (pr?.kid("w:vMerge") != null && merge.isEmpty())) {
                        val above = grid.lastOrNull { it.column == column && it.row + it.rowSpan == rowIndex }
                        if (above != null) {
                            above.rowSpan += 1
                            for (c in column until column + above.colSpan) covered += rowIndex to c
                        }
                        column += max(span, above?.colSpan ?: span)
                        continue
                    }
                    val cell = Cell(rowIndex, column, span.coerceAtLeast(1), 1, cellEl)
                    grid += cell
                    for (c in column until column + cell.colSpan) covered += rowIndex to c
                    column += cell.colSpan
                }
            }
            val columns = covered.maxOfOrNull { it.second }?.plus(1) ?: 1
            val content = max(40f, setup.width - setup.left - setup.right)
            val specified = table.kids("w:tblGrid").firstOrNull()?.kids("w:gridCol").orEmpty()
                .map { OfficeDraw.twips(it.attrAny("w:w", "w").toLongOrNull() ?: 0L) }
            val raw = if (specified.size >= columns && specified.all { it > 0f }) {
                specified.take(columns)
            } else {
                List(columns) { content / columns }
            }
            val sum = raw.sum().takeIf { it > 0f } ?: content
            val target = tableWidth(table, content, sum)
            val scale = target / sum
            val widths = raw.map { it * scale }
            val heights = FloatArray(rows.size) { 4f }
            for (cell in grid) {
                val width = (0 until cell.colSpan).sumOf { widths.getOrElse(cell.column + it) { 0f }.toDouble() }.toFloat()
                val needed = measure(cell.element, width - 8f, styles, numbering, zip, rels) + 4f
                if (cell.rowSpan <= 1) heights[cell.row] = max(heights[cell.row], needed)
            }
            rows.forEachIndexed { index, row ->
                val rule = row.kid("w:trPr")?.kid("w:trHeight")
                val specifiedHeight = OfficeDraw.twips(rule?.attrAny("w:val", "val")?.toLongOrNull() ?: 0L)
                if (specifiedHeight > 0f) heights[index] = max(heights[index], specifiedHeight)
            }
            for (cell in grid) {
                if (cell.rowSpan <= 1) continue
                val spanHeight = (0 until cell.rowSpan).sumOf { heights.getOrElse(cell.row + it) { 0f }.toDouble() }.toFloat()
                val width = (0 until cell.colSpan).sumOf { widths.getOrElse(cell.column + it) { 0f }.toDouble() }.toFloat()
                val needed = measure(cell.element, width - 8f, styles, numbering, zip, rels) + 4f
                if (needed > spanHeight) heights[cell.row + cell.rowSpan - 1] += needed - spanHeight
            }
            val headerRows = rows.takeWhile { it.kid("w:trPr")?.flag("w:tblHeader") == true }
            var rowIndex = 0
            while (rowIndex < rows.size) {
                val room = setup.height - setup.bottom - y
                if (heights[rowIndex] > room && y > setup.top + 1f && heights[rowIndex] < setup.height - setup.top - setup.bottom) {
                    breakPage()
                    if (headerRows.isNotEmpty() && rowIndex >= headerRows.size) {
                        paintRows(0, headerRows.size, grid, widths, heights, styles, numbering, zip, rels)
                    }
                }
                paintRows(rowIndex, rowIndex + 1, grid, widths, heights, styles, numbering, zip, rels)
                rowIndex += 1
            }
        }

        private fun paintRows(
            from: Int,
            until: Int,
            grid: List<Cell>,
            widths: List<Float>,
            heights: FloatArray,
            styles: Styles,
            numbering: Numbering,
            zip: java.util.zip.ZipFile,
            rels: Map<String, String>,
        ) {
            for (index in from until until) {
                var x = setup.left
                val rowHeight = heights.getOrElse(index) { 0f }
                val origins = grid.filter { it.row == index }
                var column = 0
                while (column < widths.size) {
                    val cell = origins.firstOrNull { it.column == column }
                    val span = cell?.colSpan ?: 1
                    val width = (0 until span).sumOf { widths.getOrElse(column + it) { 0f }.toDouble() }.toFloat()
                    if (cell != null) {
                        val height = (0 until cell.rowSpan).sumOf { heights.getOrElse(cell.row + it) { rowHeight }.toDouble() }.toFloat()
                        val fill = shade(cell.element)
                        marks += OfficeBox(x, y, width, height, fill = fill, stroke = OfficeDraw.GRID)
                        paintCell(cell.element, x + 4f, y + 2f, width - 8f, styles, numbering, zip, rels)
                    }
                    x += width
                    column += span
                }
                y += rowHeight
            }
        }

        private fun paintCell(
            cell: XmlElem,
            left: Float,
            top: Float,
            width: Float,
            styles: Styles,
            numbering: Numbering,
            zip: java.util.zip.ZipFile,
            rels: Map<String, String>,
        ) {
            val savedLeft = setup.left
            val savedRight = setup.right
            val savedTop = setup.top
            val savedY = y
            setup = setup.copy(left = left, right = setup.width - (left + width), top = top)
            y = top
            for (child in cell.children()) {
                when (child.tagName()) {
                    "w:p" -> paragraph(child, styles, numbering, zip, rels)
                    "w:tbl" -> table(child, styles, numbering, zip, rels)
                }
            }
            y = savedY
            setup = setup.copy(left = savedLeft, right = savedRight, top = savedTop)
        }

        private fun measure(
            cell: XmlElem,
            width: Float,
            styles: Styles,
            numbering: Numbering,
            zip: java.util.zip.ZipFile,
            rels: Map<String, String>,
        ): Float {
            val probe = Flow(setup.copy(left = 0f, right = 0f, top = 0f, bottom = 0f, width = width, height = 100000f))
            for (child in cell.children()) {
                when (child.tagName()) {
                    "w:p" -> probe.paragraph(child, styles, numbering, zip, rels)
                    "w:tbl" -> probe.table(child, styles, numbering, zip, rels)
                }
            }
            return probe.y
        }

        private fun paintAbsolute(box: Absolute, styles: Styles, numbering: Numbering, zip: java.util.zip.ZipFile, rels: Map<String, String>) {
            val pivotX = box.x + box.width / 2f
            val pivotY = box.y + box.height / 2f
            if (box.bytes != null) {
                marks += OfficePicture(box.x, box.y, box.width, box.height, box.bytes, box.rotation, pivotX, pivotY)
            }
            if (box.blocks.isEmpty()) return
            marks += OfficeBox(box.x, box.y, box.width, box.height, rotation = box.rotation, pivotX = pivotX, pivotY = pivotY)
            val probe = Flow(setup)
            probe.y = box.y + 4f
            val saved = probe.setup
            probe.setup = saved.copy(left = box.x + 4f, right = setup.width - (box.x + box.width - 4f), top = box.y + 4f)
            for (child in box.blocks) {
                when (child.tagName()) {
                    "w:p" -> probe.paragraph(child, styles, numbering, zip, rels)
                    "w:tbl" -> probe.table(child, styles, numbering, zip, rels)
                }
            }
            for (mark in probe.marks) {
                marks += when (mark) {
                    is OfficeGlyphs -> mark.copy(
                        rotation = box.rotation,
                        pivotX = pivotX,
                        pivotY = pivotY,
                        clipLeft = box.x,
                        clipTop = box.y,
                        clipRight = box.x + box.width,
                        clipBottom = box.y + box.height,
                    )
                    else -> mark
                }
            }
        }

        private fun chrome(zip: java.util.zip.ZipFile, part: String?, top: Float, bottom: Float): List<OfficeMark> {
            if (part == null) return emptyList()
            val probe = Flow(setup.copy(top = top, bottom = setup.height - bottom))
            probe.y = top
            val body = OfficeZip.parse(zip, part) ?: return emptyList()
            for (paragraph in body.getElementsByTag("w:p")) {
                if (probe.y > bottom) break
                probe.paragraph(paragraph, Styles.EMPTY, Numbering.EMPTY, zip, rels = emptyMap())
            }
            return probe.marks.toList()
        }

        private fun ensure(height: Float) {
            val limit = setup.height - setup.bottom
            val room = limit - setup.top
            if (height >= room) return
            if (y > setup.top + 0.5f && y + height > limit) breakPage()
        }

        private fun breakPage() {
            if (marks.isEmpty() && kotlin.math.abs(y - setup.top) < 0.5f) return
            emit()
            y = setup.top
        }

        private fun emit() {
            if (built.size > 500) return
            built += OfficePage(setup.width, setup.height, header + marks.toList() + footer)
            marks.clear()
        }
    }

    private fun collect(
        element: XmlElem,
        face: Face,
        chunks: MutableList<Chunk>,
        absolutes: MutableList<Absolute>,
        zip: java.util.zip.ZipFile,
        rels: Map<String, String>,
    ) {
        for (child in element.children()) {
            when (child.tagName()) {
                "w:r" -> run(child, face, chunks, absolutes, zip, rels)
                "w:hyperlink", "w:ins", "w:smartTag", "w:sdt", "w:customXml", "w:fldSimple" ->
                    collect(child, face, chunks, absolutes, zip, rels)
                "mc:AlternateContent" -> {
                    val pick = child.kid("mc:Choice") ?: child.kid("mc:Fallback")
                    if (pick != null) collect(pick, face, chunks, absolutes, zip, rels)
                }
            }
        }
    }

    private fun run(
        run: XmlElem,
        face: Face,
        chunks: MutableList<Chunk>,
        absolutes: MutableList<Absolute>,
        zip: java.util.zip.ZipFile,
        rels: Map<String, String>,
    ) {
        val runFace = face.with(run.kid("w:rPr"))
        for (part in run.children()) {
            when (part.tagName()) {
                "w:t" -> chunks += Chunk.Text(part.wholeText(), runFace)
                "w:tab" -> chunks += Chunk.Text("\t", runFace)
                "w:br", "w:cr" -> {
                    val type = part.attrAny("w:type", "type")
                    chunks += if (type == "page" || type == "column") Chunk.PageBreak else Chunk.LineBreak
                }
                "w:lastRenderedPageBreak" -> chunks += Chunk.PageBreak
                "w:drawing", "w:pict" -> drawing(part, chunks, absolutes, zip, rels)
            }
        }
    }

    private fun drawing(
        drawing: XmlElem,
        chunks: MutableList<Chunk>,
        absolutes: MutableList<Absolute>,
        zip: java.util.zip.ZipFile,
        rels: Map<String, String>,
    ) {
        val extent = drawing.getElementsByTag("wp:extent").firstOrNull()
        val width = OfficeDraw.emu(extent?.attr("cx")?.toLongOrNull() ?: 0L)
        val height = OfficeDraw.emu(extent?.attr("cy")?.toLongOrNull() ?: 0L)
        val blip = drawing.getElementsByTag("a:blip").firstOrNull()
            ?: drawing.getElementsByTag("v:imagedata").firstOrNull()
        val embed = blip?.attrAny("r:embed", "r:id").orEmpty()
        val target = rels[embed]?.let { OfficeZip.resolve("word/document.xml", it) }
        val bytes = target?.let { OfficeZip.bytes(zip, it) }
        val textBox = drawing.getElementsByTag("w:txbxContent").firstOrNull()
        val anchor = drawing.getElementsByTag("wp:anchor").firstOrNull()
        if (anchor != null && textBox != null && width > 0f && height > 0f) {
            val x = position(anchor, "wp:positionH", width, page = true)
            val y = position(anchor, "wp:positionV", height, page = false)
            val rot = drawing.getElementsByTag("a:xfrm").firstOrNull()?.attr("rot")?.toLongOrNull()?.div(60000f) ?: 0f
            absolutes += Absolute(x, y, width, height, textBox.children(), rot)
            return
        }
        if (bytes != null && width > 0f && height > 0f) {
            if (anchor != null) {
                val x = position(anchor, "wp:positionH", width, page = true)
                val y = position(anchor, "wp:positionV", height, page = false)
                absolutes += Absolute(x, y, width, height, emptyList(), 0f, bytes)
            } else {
                chunks += Chunk.Image(bytes, width, height)
            }
        }
    }

    private fun position(anchor: XmlElem, tag: String, size: Float, page: Boolean): Float {
        val node = anchor.getElementsByTag(tag).firstOrNull() ?: return if (page) 72f else 72f
        val offset = node.getElementsByTag("wp:posOffset").firstOrNull()?.wholeText()?.trim()?.toLongOrNull()
        val relative = node.attr("relativeFrom")
        val base = if (relative == "page") 0f else 72f
        if (offset != null) return base + OfficeDraw.emu(offset)
        return base
    }

    private fun rowsOf(table: XmlElem): List<XmlElem> {
        val rows = mutableListOf<XmlElem>()
        fun walk(element: XmlElem) {
            for (child in element.children()) {
                when (child.tagName()) {
                    "w:tr" -> rows += child
                    "w:tc", "w:p" -> Unit
                    else -> walk(child)
                }
            }
        }
        walk(table)
        return rows
    }

    private fun cellsOf(row: XmlElem): List<XmlElem> {
        val cells = mutableListOf<XmlElem>()
        fun walk(element: XmlElem) {
            for (child in element.children()) {
                when (child.tagName()) {
                    "w:tc" -> cells += child
                    "w:p", "w:tbl" -> Unit
                    else -> walk(child)
                }
            }
        }
        walk(row)
        return cells
    }

    private fun shade(cell: XmlElem): Int? {
        val fill = cell.kid("w:tcPr")?.kid("w:shd")?.attrAny("w:fill", "fill").orEmpty()
        if (fill.isBlank() || fill.equals("auto", true)) return null
        return OfficeDraw.rgb(fill)
    }

    private fun tableWidth(table: XmlElem, content: Float, gridSum: Float): Float {
        val pr = table.kid("w:tblPr")?.kid("w:tblW") ?: return min(gridSum, content)
        val value = pr.attrAny("w:w", "w").toLongOrNull() ?: return min(gridSum, content)
        val type = pr.attrAny("w:type", "type")
        val specified = when (type) {
            "pct" -> content * (value / 5000f)
            "dxa" -> OfficeDraw.twips(value)
            else -> gridSum
        }
        return min(content, specified.takeIf { it > 0f } ?: gridSum)
    }

    private fun tokens(text: String): List<String> {
        val out = mutableListOf<String>()
        val latin = StringBuilder()
        fun flush() {
            if (latin.isNotEmpty()) {
                out += latin.toString()
                latin.clear()
            }
        }
        for (ch in text) {
            when {
                ch == '\t' -> {
                    flush()
                    out += "    "
                }
                ch == '\n' -> flush()
                ch.isWhitespace() -> {
                    flush()
                    out += " "
                }
                OfficeDraw.wide(ch) -> {
                    flush()
                    out += ch.toString()
                }
                else -> latin.append(ch)
            }
        }
        flush()
        return out
    }

    private data class Setup(
        val width: Float,
        val height: Float,
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val header: Float,
        val footer: Float,
        val headerPart: String?,
        val footerPart: String?,
    )

    private fun parseSect(sect: XmlElem?, rels: Map<String, String>): Setup {
        val size = sect?.kid("w:pgSz")
        var width = OfficeDraw.twips(size?.attrAny("w:w", "w")?.toLongOrNull() ?: 11906L)
        var height = OfficeDraw.twips(size?.attrAny("w:h", "h")?.toLongOrNull() ?: 16838L)
        if (size?.attrAny("w:orient", "orient") == "landscape" && width < height) {
            val swap = width
            width = height
            height = swap
        }
        val mar = sect?.kid("w:pgMar")
        fun edge(name: String, fallback: Long) = OfficeDraw.twips(mar?.attrAny("w:$name", name)?.toLongOrNull() ?: fallback)
        val headerRef = sect?.kids("w:headerReference")?.firstOrNull { it.attrAny("w:type", "type").let { type -> type.isEmpty() || type == "default" } }
            ?: sect?.kid("w:headerReference")
        val footerRef = sect?.kids("w:footerReference")?.firstOrNull { it.attrAny("w:type", "type").let { type -> type.isEmpty() || type == "default" } }
            ?: sect?.kid("w:footerReference")
        return Setup(
            width = width,
            height = height,
            left = edge("left", 1440),
            right = edge("right", 1440),
            top = edge("top", 1440),
            bottom = edge("bottom", 1440),
            header = edge("header", 720),
            footer = edge("footer", 720),
            headerPart = headerRef?.attr("r:id")?.let { rels[it] }?.let { OfficeZip.resolve("word/document.xml", it) },
            footerPart = footerRef?.attr("r:id")?.let { rels[it] }?.let { OfficeZip.resolve("word/document.xml", it) },
        )
    }

    private enum class Align { LEFT, CENTER, RIGHT }

    private data class Face(
        val size: Float,
        val bold: Boolean,
        val italic: Boolean,
        val color: Int,
        val align: Align,
        val before: Float,
        val after: Float,
        val lineMul: Float,
        val lineExact: Float?,
        val left: Float,
        val right: Float,
        val first: Float,
        val hanging: Float,
        val breakBefore: Boolean,
    ) {
        fun with(rPr: XmlElem?): Face {
            if (rPr == null) return this
            val size = rPr.kid("w:sz")?.attrAny("w:val", "val")?.toFloatOrNull()?.div(2f) ?: this.size
            val color = OfficeDraw.rgb(rPr.kid("w:color")?.attrAny("w:val", "val")) ?: this.color
            return copy(
                size = size,
                bold = if (rPr.kid("w:b") != null) rPr.flag("w:b") else bold,
                italic = if (rPr.kid("w:i") != null) rPr.flag("w:i") else italic,
                color = color,
            )
        }
    }

    private data class Para(val face: Face, val align: Align, val before: Float, val after: Float, val lineMul: Float, val lineExact: Float?, val left: Float, val right: Float, val first: Float, val hanging: Float, val breakBefore: Boolean)

    private class Styles(private val byId: Map<String, RawStyle>, private val defaults: Face) {
        fun paragraph(element: XmlElem): Para {
            val styleId = element.kid("w:pPr")?.kid("w:pStyle")?.attrAny("w:val", "val").orEmpty()
            var face = defaults
            for (style in chain(styleId)) face = style.apply(face)
            val level = HEADING.find(styleId.trim())?.groupValues?.get(1)?.toIntOrNull()
            if (chain(styleId).none { it.size != null } && level != null) {
                face = face.copy(size = (22 - level.coerceIn(1, 6) * 2).toFloat(), bold = true)
            }
            val pPr = element.kid("w:pPr")
            face = face.with(pPr?.kid("w:rPr")).let { pPr?.let { pr -> applyParagraph(it, pr) } ?: it }
            face = face.with(element.kid("w:pPr")?.kid("w:rPr"))
            return Para(face, face.align, face.before, face.after, face.lineMul, face.lineExact, face.left, face.right, face.first, face.hanging, face.breakBefore)
        }

        private fun chain(id: String): List<RawStyle> {
            val out = mutableListOf<RawStyle>()
            var current = id
            val seen = HashSet<String>()
            while (current.isNotBlank() && seen.add(current)) {
                val style = byId[current] ?: break
                out += style
                current = style.basedOn.orEmpty()
            }
            return out.asReversed()
        }

        companion object {
            val EMPTY = Styles(emptyMap(), defaultFace())
        }
    }

    private data class RawStyle(
        val basedOn: String?,
        val size: Float?,
        val bold: Boolean?,
        val italic: Boolean?,
        val color: Int?,
        val align: Align?,
        val before: Float?,
        val after: Float?,
        val lineMul: Float?,
        val lineExact: Float?,
        val left: Float?,
        val right: Float?,
        val first: Float?,
        val hanging: Float?,
        val breakBefore: Boolean?,
    ) {
        fun apply(face: Face): Face = applyParagraph(
            face.copy(
                size = size ?: face.size,
                bold = bold ?: face.bold,
                italic = italic ?: face.italic,
                color = color ?: face.color,
            ),
            this,
        )
    }

    private fun applyParagraph(face: Face, style: RawStyle): Face = face.copy(
        align = style.align ?: face.align,
        before = style.before ?: face.before,
        after = style.after ?: face.after,
        lineMul = style.lineMul ?: face.lineMul,
        lineExact = style.lineExact ?: face.lineExact,
        left = style.left ?: face.left,
        right = style.right ?: face.right,
        first = style.first ?: face.first,
        hanging = style.hanging ?: face.hanging,
        breakBefore = style.breakBefore ?: face.breakBefore,
    )

    private fun applyParagraph(face: Face, pPr: XmlElem): Face {
        val spacing = pPr.kid("w:spacing")
        val ind = pPr.kid("w:ind")
        val lineRule = spacing?.attrAny("w:lineRule", "lineRule").orEmpty()
        val line = spacing?.attrAny("w:line", "line")?.toLongOrNull()
        return face.copy(
            align = alignOf(pPr.kid("w:jc")?.attrAny("w:val", "val").orEmpty()) ?: face.align,
            before = spacing?.attrAny("w:before", "before")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.before,
            after = spacing?.attrAny("w:after", "after")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.after,
            lineMul = if (line != null && lineRule != "exact") (line / 240f) * 1.15f else face.lineMul,
            lineExact = if (line != null && lineRule == "exact") OfficeDraw.twips(line) else face.lineExact,
            left = ind?.attrAny("w:left", "w:start", "left", "start")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.left,
            right = ind?.attrAny("w:right", "w:end", "right", "end")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.right,
            first = ind?.attrAny("w:firstLine", "firstLine")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.first,
            hanging = ind?.attrAny("w:hanging", "hanging")?.toLongOrNull()?.let(OfficeDraw::twips) ?: face.hanging,
            breakBefore = if (pPr.flag("w:pageBreakBefore")) true else face.breakBefore,
        )
    }

    private fun alignOf(value: String): Align? = when (value) {
        "center" -> Align.CENTER
        "right", "end" -> Align.RIGHT
        "left", "start", "both", "distribute" -> Align.LEFT
        else -> null
    }

    private fun styles(xml: String): Styles {
        if (xml.isBlank()) return Styles(emptyMap(), defaultFace())
        val root = OfficeZip.xml(xml)
        var face = defaultFace()
        val defaults = root.getElementsByTag("w:docDefaults").firstOrNull()
        val defaultSize = defaults?.getElementsByTag("w:sz")?.firstOrNull()?.attrAny("w:val", "val")?.toFloatOrNull()
        if (defaultSize != null) face = face.copy(size = defaultSize / 2f)
        val map = linkedMapOf<String, RawStyle>()
        for (style in root.getElementsByTag("w:style")) {
            val id = style.attrAny("w:styleId", "styleId")
            if (id.isBlank()) continue
            val rPr = style.kid("w:rPr")
            val pPr = style.kid("w:pPr")
            val spacing = pPr?.kid("w:spacing")
            val ind = pPr?.kid("w:ind")
            val lineRule = spacing?.attrAny("w:lineRule", "lineRule").orEmpty()
            val line = spacing?.attrAny("w:line", "line")?.toLongOrNull()
            map[id] = RawStyle(
                basedOn = style.kid("w:basedOn")?.attrAny("w:val", "val"),
                size = rPr?.kid("w:sz")?.attrAny("w:val", "val")?.toFloatOrNull()?.div(2f),
                bold = rPr?.kid("w:b")?.let { rPr.flag("w:b") },
                italic = rPr?.kid("w:i")?.let { rPr.flag("w:i") },
                color = OfficeDraw.rgb(rPr?.kid("w:color")?.attrAny("w:val", "val")),
                align = alignOf(pPr?.kid("w:jc")?.attrAny("w:val", "val").orEmpty()),
                before = spacing?.attrAny("w:before", "before")?.toLongOrNull()?.let(OfficeDraw::twips),
                after = spacing?.attrAny("w:after", "after")?.toLongOrNull()?.let(OfficeDraw::twips),
                lineMul = if (line != null && lineRule != "exact") (line / 240f) * 1.15f else null,
                lineExact = if (line != null && lineRule == "exact") OfficeDraw.twips(line) else null,
                left = ind?.attrAny("w:left", "w:start")?.toLongOrNull()?.let(OfficeDraw::twips),
                right = ind?.attrAny("w:right", "w:end")?.toLongOrNull()?.let(OfficeDraw::twips),
                first = ind?.attrAny("w:firstLine")?.toLongOrNull()?.let(OfficeDraw::twips),
                hanging = ind?.attrAny("w:hanging")?.toLongOrNull()?.let(OfficeDraw::twips),
                breakBefore = pPr?.flag("w:pageBreakBefore"),
            )
        }
        return Styles(map, face)
    }

    private fun defaultFace() = Face(11f, false, false, OfficeDraw.BLACK, Align.LEFT, 0f, 0f, 1.2f, null, 0f, 0f, 0f, 0f, false)

    private class Numbering(private val levels: Map<String, Map<Int, String>>) {
        private val counts = HashMap<String, IntArray>()

        fun prefix(paragraph: XmlElem): String? {
            val num = paragraph.kid("w:pPr")?.kid("w:numPr") ?: return null
            val id = num.kid("w:numId")?.attrAny("w:val", "val").orEmpty()
            val level = num.kid("w:ilvl")?.attrAny("w:val", "val")?.toIntOrNull() ?: 0
            val format = levels[id]?.get(level) ?: "bullet"
            val counters = counts.getOrPut(id.ifBlank { "list" }) { IntArray(9) }
            counters[level.coerceIn(0, 8)] += 1
            for (deeper in level + 1 until 9) counters[deeper] = 0
            return if (format == "bullet") "• " else "${counters[level.coerceIn(0, 8)]}. "
        }

        companion object {
            val EMPTY = Numbering(emptyMap())
        }
    }

    private fun numbering(xml: String): Numbering {
        if (xml.isBlank()) return Numbering.EMPTY
        val root = OfficeZip.xml(xml)
        val abstracts = HashMap<String, Map<Int, String>>()
        for (abs in root.getElementsByTag("w:abstractNum")) {
            val id = abs.attrAny("w:abstractNumId", "abstractNumId")
            val map = abs.getElementsByTag("w:lvl").associate { level ->
                val ilvl = level.attrAny("w:ilvl", "ilvl").toIntOrNull() ?: 0
                val fmt = level.kid("w:numFmt")?.attrAny("w:val", "val").orEmpty()
                ilvl to if (fmt == "bullet") "bullet" else "decimal"
            }
            abstracts[id] = map
        }
        val nums = HashMap<String, Map<Int, String>>()
        for (num in root.getElementsByTag("w:num")) {
            val id = num.attrAny("w:numId", "numId")
            val abs = num.kid("w:abstractNumId")?.attrAny("w:val", "val").orEmpty()
            abstracts[abs]?.let { nums[id] = it }
        }
        return Numbering(nums)
    }

    private sealed class Chunk {
        data class Text(val text: String, val face: Face, val width: Float = 0f) : Chunk()
        data object LineBreak : Chunk()
        data object PageBreak : Chunk()
        class Image(val bytes: ByteArray, val width: Float, val height: Float) : Chunk()
    }

    private class Cell(val row: Int, val column: Int, val colSpan: Int, var rowSpan: Int, val element: XmlElem)

    private class Absolute(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val blocks: List<XmlElem>,
        val rotation: Float,
        val bytes: ByteArray? = null,
    )
}

private fun List<OfficePage>.hasContent(): Boolean = any { page ->
    page.marks.any {
        it is OfficePicture || it is OfficeBox || (it is OfficeGlyphs && it.text.isNotBlank())
    }
}
