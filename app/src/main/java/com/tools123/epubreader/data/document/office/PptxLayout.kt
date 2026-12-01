package com.tools123.epubreader.data.document.office

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import java.io.File
import kotlin.math.max

object PptxLayout {

    fun read(source: File): List<OfficePage> {
        val pages = try {
            OfficeZip.open(source) { zip -> place(zip) }
        } catch (e: LocalizedException) {
            throw e
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_pptx_unreadable), e)
        }
        if (pages.none { page -> page.marks.any { it is OfficeGlyphs && it.text.isNotBlank() || it is OfficePicture || it is OfficeBox } }) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        return pages
    }

    private fun place(zip: java.util.zip.ZipFile): List<OfficePage> {
        val root = OfficeZip.parse(zip, "ppt/presentation.xml")
            ?: throw LocalizedException(text(R.string.error_pptx_unreadable))
        val size = root.getElementsByTag("p:sldSz").firstOrNull()
        val width = OfficeDraw.emu(size?.attr("cx")?.toLongOrNull() ?: 9_144_000L)
        val height = OfficeDraw.emu(size?.attr("cy")?.toLongOrNull() ?: 6_858_000L)
        val names = slideParts(zip, root)
        return names.mapNotNull { name ->
            val slideRoot = OfficeZip.parse(zip, name) ?: return@mapNotNull null
            val slideRels = OfficeZip.rels(OfficeZip.text(zip, relsName(name)).orEmpty())
            slide(slideRoot, width, height, zip, name, slideRels)
        }
    }

    internal fun slideParts(zip: java.util.zip.ZipFile, root: XmlElem? = OfficeZip.parse(zip, "ppt/presentation.xml")): List<String> {
        val rels = OfficeZip.rels(OfficeZip.text(zip, "ppt/_rels/presentation.xml.rels").orEmpty())
        val listed = root?.getElementsByTag("p:sldId").orEmpty().mapNotNull { slide ->
            rels[slide.attr("r:id")]?.let { OfficeZip.resolve("ppt/presentation.xml", it) }
        }
        return listed.ifEmpty {
            zip.entries().toList().map { it.name }
                .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") && "/_rels/" !in it }
                .sortedBy { Regex("slide(\\d+)\\.xml").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        }
    }

    private fun relsName(part: String): String {
        val slash = part.lastIndexOf('/')
        val dir = if (slash < 0) "" else part.substring(0, slash + 1)
        val file = if (slash < 0) part else part.substring(slash + 1)
        return "${dir}_rels/$file.rels"
    }

    private fun slide(
        root: XmlElem,
        width: Float,
        height: Float,
        zip: java.util.zip.ZipFile,
        part: String,
        rels: Map<String, String>,
    ): OfficePage {
        val marks = mutableListOf<OfficeMark>()
        val background = root.getElementsByTag("p:bg").firstOrNull()?.let { colorOf(it) }
        if (background != null) marks += OfficeBox(0f, 0f, width, height, fill = background)
        val tree = root.getElementsByTag("p:spTree").firstOrNull()
        if (tree != null) {
            walk(tree, marks, zip, part, rels, width, height) { x, y -> x to y }
        }
        return OfficePage(width, height, marks)
    }

    private fun walk(
        parent: XmlElem,
        marks: MutableList<OfficeMark>,
        zip: java.util.zip.ZipFile,
        part: String,
        rels: Map<String, String>,
        pageWidth: Float,
        pageHeight: Float,
        map: (Float, Float) -> Pair<Float, Float>,
    ) {
        for (child in parent.children()) {
            when (child.tagName()) {
                "p:sp" -> shape(child, marks, pageWidth, pageHeight, map)
                "p:pic" -> picture(child, marks, zip, part, rels, map)
                "p:graphicFrame" -> frame(child, marks, map)
                "p:grpSp" -> group(child, marks, zip, part, rels, pageWidth, pageHeight, map)
                "mc:AlternateContent" -> {
                    val pick = child.kid("mc:Choice") ?: child.kid("mc:Fallback")
                    if (pick != null) walk(pick, marks, zip, part, rels, pageWidth, pageHeight, map)
                }
            }
        }
    }

    private fun group(
        group: XmlElem,
        marks: MutableList<OfficeMark>,
        zip: java.util.zip.ZipFile,
        part: String,
        rels: Map<String, String>,
        pageWidth: Float,
        pageHeight: Float,
        map: (Float, Float) -> Pair<Float, Float>,
    ) {
        val xfrm = group.kid("p:grpSpPr")?.children()?.firstOrNull { it.tagName().endsWith("xfrm") }
        val off = xfrm?.children()?.firstOrNull { it.tagName().endsWith("off") }
        val ext = xfrm?.children()?.firstOrNull { it.tagName().endsWith("ext") }
        val chOff = xfrm?.children()?.firstOrNull { it.tagName().endsWith("chOff") }
        val chExt = xfrm?.children()?.firstOrNull { it.tagName().endsWith("chExt") }
        val originX = OfficeDraw.emu(off?.attr("x")?.toLongOrNull() ?: 0L)
        val originY = OfficeDraw.emu(off?.attr("y")?.toLongOrNull() ?: 0L)
        val width = OfficeDraw.emu(ext?.attr("cx")?.toLongOrNull() ?: 0L)
        val height = OfficeDraw.emu(ext?.attr("cy")?.toLongOrNull() ?: 0L)
        val childX = OfficeDraw.emu(chOff?.attr("x")?.toLongOrNull() ?: 0L)
        val childY = OfficeDraw.emu(chOff?.attr("y")?.toLongOrNull() ?: 0L)
        val childW = OfficeDraw.emu(chExt?.attr("cx")?.toLongOrNull() ?: 0L)
        val childH = OfficeDraw.emu(chExt?.attr("cy")?.toLongOrNull() ?: 0L)
        val sx = if (childW == 0f) 1f else width / childW
        val sy = if (childH == 0f) 1f else height / childH
        val next: (Float, Float) -> Pair<Float, Float> = { x, y ->
            map(originX + (x - childX) * sx, originY + (y - childY) * sy)
        }
        walk(group, marks, zip, part, rels, pageWidth, pageHeight, next)
    }

    private fun shape(
        shape: XmlElem,
        marks: MutableList<OfficeMark>,
        pageWidth: Float,
        pageHeight: Float,
        map: (Float, Float) -> Pair<Float, Float>,
    ) {
        val body = shape.kid("p:txBody") ?: return
        val box = bounds(shape.kid("p:spPr"), pageWidth, pageHeight, map)
        val rotation = rotation(shape.kid("p:spPr"))
        val pivotX = box.x + box.width / 2f
        val pivotY = box.y + box.height / 2f
        val fill = shape.kid("p:spPr")?.let { fillOf(it) }
        if (fill != null) {
            marks += OfficeBox(box.x, box.y, box.width, box.height, fill = fill, rotation = rotation, pivotX = pivotX, pivotY = pivotY)
        }
        val insets = insets(body.kid("a:bodyPr"))
        val anchor = body.kid("a:bodyPr")?.attr("anchor").orEmpty()
        val paragraphs = paragraphs(body, box.width - insets.left - insets.right)
        if (paragraphs.all { paragraph -> paragraph.lines.all { line -> line.all { it.text.isBlank() } } }) return
        val block = paragraphs.sumOf { (it.lines.size * it.lineHeight).toDouble() }.toFloat()
        var cursor = when (anchor) {
            "ctr" -> box.y + (box.height - block) / 2f
            "b" -> box.y + box.height - insets.bottom - block
            else -> box.y + insets.top
        }
        for (paragraph in paragraphs) {
            for (line in paragraph.lines) {
                val lineWidth = line.sumOf { OfficeDraw.width(it.text, it.size).toDouble() }.toFloat()
                var x = when (paragraph.align) {
                    "ctr" -> box.x + (box.width - lineWidth) / 2f
                    "r" -> box.x + box.width - insets.right - lineWidth
                    else -> box.x + insets.left
                }
                val baseline = cursor + paragraph.size * 0.8f
                for (run in line) {
                    if (run.text.isNotBlank()) {
                        marks += OfficeGlyphs(
                            text = run.text,
                            x = x,
                            baseline = baseline,
                            size = run.size,
                            bold = run.bold,
                            italic = run.italic,
                            color = run.color,
                            rotation = rotation,
                            pivotX = pivotX,
                            pivotY = pivotY,
                            clipLeft = box.x,
                            clipTop = box.y,
                            clipRight = box.x + box.width,
                            clipBottom = box.y + box.height,
                        )
                    }
                    x += OfficeDraw.width(run.text, run.size)
                }
                cursor += paragraph.lineHeight
            }
        }
    }

    private fun picture(
        pic: XmlElem,
        marks: MutableList<OfficeMark>,
        zip: java.util.zip.ZipFile,
        part: String,
        rels: Map<String, String>,
        map: (Float, Float) -> Pair<Float, Float>,
    ) {
        val box = bounds(pic.kid("p:spPr"), 0f, 0f, map)
        if (box.width <= 0f || box.height <= 0f) return
        val embed = pic.getElementsByTag("a:blip").firstOrNull()?.attrAny("r:embed", "r:link").orEmpty()
        val target = rels[embed]?.let { OfficeZip.resolve(part, it) } ?: return
        val bytes = OfficeZip.bytes(zip, target) ?: return
        val rotation = rotation(pic.kid("p:spPr"))
        marks += OfficePicture(box.x, box.y, box.width, box.height, bytes, rotation, box.x + box.width / 2f, box.y + box.height / 2f)
    }

    private fun frame(frame: XmlElem, marks: MutableList<OfficeMark>, map: (Float, Float) -> Pair<Float, Float>) {
        val xfrm = frame.children().firstOrNull { it.tagName().endsWith("xfrm") } ?: return
        val off = xfrm.children().firstOrNull { it.tagName().endsWith("off") } ?: return
        val (x, y) = map(OfficeDraw.emu(off.attr("x").toLongOrNull() ?: 0L), OfficeDraw.emu(off.attr("y").toLongOrNull() ?: 0L))
        val table = frame.getElementsByTag("a:tbl").firstOrNull() ?: return
        val columns = table.kid("a:tblGrid")?.children()?.filter { it.tagName().endsWith("gridCol") }.orEmpty()
            .map { OfficeDraw.emu(it.attr("w").toLongOrNull() ?: 0L) }
        var cursorY = y
        for (row in table.children().filter { it.tagName() == "a:tr" }) {
            val rowHeight = OfficeDraw.emu(row.attr("h").toLongOrNull() ?: 0L)
            var cursorX = x
            val cells = row.children().filter { it.tagName() == "a:tc" }
            cells.forEachIndexed { index, cell ->
                val width = columns.getOrElse(index) { 80f }
                val fill = cell.kid("a:tcPr")?.let { fillOf(it) }
                marks += OfficeBox(cursorX, cursorY, width, rowHeight, fill = fill, stroke = OfficeDraw.GRID)
                val body = cell.kid("a:txBody")
                if (body != null) {
                    val paragraphs = paragraphs(body, width - 8f)
                    var textY = cursorY + 4f
                    for (paragraph in paragraphs) {
                        for (line in paragraph.lines) {
                            var textX = cursorX + 4f
                            val baseline = textY + paragraph.size * 0.8f
                            for (run in line) {
                                if (run.text.isNotBlank()) {
                                    marks += OfficeGlyphs(run.text, textX, baseline, run.size, run.bold, run.italic, run.color)
                                }
                                textX += OfficeDraw.width(run.text, run.size)
                            }
                            textY += paragraph.lineHeight
                        }
                    }
                }
                cursorX += width
            }
            cursorY += rowHeight
        }
    }

    private data class Box(val x: Float, val y: Float, val width: Float, val height: Float)

    private fun bounds(spPr: XmlElem?, pageWidth: Float, pageHeight: Float, map: (Float, Float) -> Pair<Float, Float>): Box {
        val xfrm = spPr?.children()?.firstOrNull { it.tagName().endsWith("xfrm") }
        val off = xfrm?.children()?.firstOrNull { it.tagName().endsWith("off") }
        val ext = xfrm?.children()?.firstOrNull { it.tagName().endsWith("ext") }
        if (off == null || ext == null) {
            return Box(36f, 36f, max(40f, pageWidth - 72f), max(40f, pageHeight - 72f))
        }
        val rawX = OfficeDraw.emu(off.attr("x").toLongOrNull() ?: 0L)
        val rawY = OfficeDraw.emu(off.attr("y").toLongOrNull() ?: 0L)
        val rawW = OfficeDraw.emu(ext.attr("cx").toLongOrNull() ?: 0L)
        val rawH = OfficeDraw.emu(ext.attr("cy").toLongOrNull() ?: 0L)
        val (x, y) = map(rawX, rawY)
        val (x2, y2) = map(rawX + rawW, rawY + rawH)
        return Box(x, y, max(0f, x2 - x), max(0f, y2 - y))
    }

    private fun rotation(spPr: XmlElem?): Float =
        spPr?.children()?.firstOrNull { it.tagName().endsWith("xfrm") }?.attr("rot")?.toLongOrNull()?.div(60000f) ?: 0f

    private data class Insets(val left: Float, val top: Float, val right: Float, val bottom: Float)

    private fun insets(body: XmlElem?): Insets {
        if (body == null) return Insets(7.2f, 3.6f, 7.2f, 3.6f)
        fun side(name: String, fallback: Float) = body.attr(name).toLongOrNull()?.let(OfficeDraw::emu) ?: fallback
        return Insets(side("lIns", 7.2f), side("tIns", 3.6f), side("rIns", 7.2f), side("bIns", 3.6f))
    }

    private data class Run(val text: String, val size: Float, val bold: Boolean, val italic: Boolean, val color: Int)

    private data class Paragraph(val align: String, val size: Float, val lineHeight: Float, val lines: List<List<Run>>)

    private fun paragraphs(body: XmlElem, maxWidth: Float): List<Paragraph> {
        val width = max(16f, maxWidth)
        return body.children().filter { it.tagName() == "a:p" }.map { paragraph ->
            val align = paragraph.kid("a:pPr")?.attr("algn").orEmpty()
            val defSize = paragraph.kid("a:pPr")?.kid("a:defRPr")?.attr("sz")?.toFloatOrNull()?.div(100f)
                ?: paragraph.kid("a:endParaRPr")?.attr("sz")?.toFloatOrNull()?.div(100f)
                ?: 18f
            val runs = mutableListOf<Run>()
            for (child in paragraph.children()) {
                when (child.tagName()) {
                    "a:r" -> {
                        val props = child.kid("a:rPr")
                        val size = props?.attr("sz")?.toFloatOrNull()?.div(100f) ?: defSize
                        runs += Run(
                            text = child.getElementsByTag("a:t").joinToString("") { it.wholeText() },
                            size = size,
                            bold = props?.attr("b") == "1",
                            italic = props?.attr("i") == "1",
                            color = props?.let { fillOf(it) } ?: OfficeDraw.BLACK,
                        )
                    }
                    "a:br" -> runs += Run("\n", defSize, false, false, OfficeDraw.BLACK)
                }
            }
            val size = runs.maxOfOrNull { it.size } ?: defSize
            Paragraph(align, size, size * 1.2f, wrap(runs, width))
        }
    }

    private fun wrap(runs: List<Run>, maxWidth: Float): List<List<Run>> {
        val lines = mutableListOf<MutableList<Run>>()
        var line = mutableListOf<Run>()
        var width = 0f
        fun flush() {
            lines += line
            line = mutableListOf()
            width = 0f
        }
        for (run in runs) {
            if (run.text == "\n") {
                flush()
                continue
            }
            var rest = run.text
            while (rest.isNotEmpty()) {
                var take = 0
                var piece = 0f
                for (index in rest.indices) {
                    val next = OfficeDraw.width(rest.substring(0, index + 1), run.size)
                    if (width + next > maxWidth && index > 0) break
                    val breakable = rest[index].isWhitespace() || OfficeDraw.wide(rest[index]) || index == rest.lastIndex
                    if (breakable || take == 0) {
                        take = index + 1
                        piece = next
                    }
                }
                if (take == 0) break
                line += run.copy(text = rest.take(take))
                width += piece
                rest = rest.substring(take)
                if (rest.isNotEmpty() && (rest.first().isWhitespace() || width >= maxWidth)) {
                    rest = rest.trimStart()
                    flush()
                }
            }
        }
        if (line.isNotEmpty()) lines += line
        return if (lines.isEmpty()) listOf(emptyList()) else lines
    }

    private fun fillOf(element: XmlElem): Int? {
        if (element.children().any { it.tagName() == "a:noFill" }) return null
        val solid = element.children().firstOrNull { it.tagName() == "a:solidFill" } ?: return null
        return colorOf(solid)
    }

    private fun colorOf(element: XmlElem): Int? {
        val srgb = element.getElementsByTag("a:srgbClr").firstOrNull()
        if (srgb != null) return OfficeDraw.rgb(srgb.attr("val"))
        val scheme = element.getElementsByTag("a:schemeClr").firstOrNull()?.attr("val").orEmpty()
        if (scheme.isBlank()) return null
        return when (scheme) {
            "bg1", "lt1", "bg2", "lt2" -> OfficeDraw.WHITE
            "accent1" -> 0xFF4472C4.toInt()
            "accent2" -> 0xFFED7D31.toInt()
            "accent3" -> 0xFFA9D08E.toInt()
            "accent4" -> 0xFFFFC000.toInt()
            "accent5" -> 0xFF5B9BD5.toInt()
            "accent6" -> 0xFF70AD47.toInt()
            else -> OfficeDraw.BLACK
        }
    }
}
