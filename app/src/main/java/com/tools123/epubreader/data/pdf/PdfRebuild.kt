package com.tools123.epubreader.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Rewrites a whole PDF from its own content: the text keeps its hierarchy (titles, headings,
 * paragraphs), pictures ride along as cropped figures, and the new edition is laid out from an
 * explicit [Request] spec — page size, margins, fonts, sizes, leading, spacing, columns, headings,
 * cover, contents and page furniture. The AI derives that spec from the user's request, so a style
 * change is a real re-design rather than a copy. The source file is never touched.
 */
object PdfRebuild {

    const val MAX_PAGES = 600
    const val MAX_FIGURES = 60

    enum class Preset(val wire: String) {
        CLASSIC("classic"), MODERN("modern"), COMPACT("compact");

        companion object {
            fun of(value: String?) = entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: MODERN
        }
    }

    enum class CoverStyle(val wire: String) {
        MINIMAL("minimal"), CLASSIC("classic"), MODERN("modern"), BAND("band");

        companion object {
            fun of(value: String?): CoverStyle? =
                entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
        }
    }

    /** One extracted paragraph, with the formatting the source used. Rects are display space. */
    data class SourceBlock(
        val page: Int,
        val text: String,
        val size: Float = 0f,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val font: String = "",
        val left: Float = 0f,
        val top: Float = 0f,
        val right: Float = 0f,
        val bottom: Float = 0f,
    )

    data class SourceImage(
        val page: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    data class SourcePage(
        val page: Int,
        val width: Float,
        val height: Float,
        val blocks: List<SourceBlock>,
        val images: List<SourceImage>,
    )

    data class Source(val pages: List<SourcePage>)

    /** A cropped region of a source page kept as a picture; [top] orders it inside its page. */
    data class Figure(val page: Int, val bitmap: Bitmap, val aspect: Float, val top: Float = 0f)

    /** A section the model placed in the body: [start] is the opening of its first paragraph. */
    data class Section(val title: String, val level: Int, val start: String)

    data class Request(
        val title: String,
        val subtitle: String,
        val description: String,
        val preset: Preset,
        val source: Source,
        val sections: List<Section>,
        val coverLabel: String,
        val tocTitle: String,
        val note: String,
        val figures: List<Figure> = emptyList(),
        val cover: Boolean = true,
        val toc: Boolean = true,
        val tocDepth: Int = 2,
        val coverStyle: CoverStyle? = null,
        val font: String? = null,
        val margin: Float? = null,
        val bodySize: Float? = null,
        val lineHeight: Float? = null,
        val paragraphGap: Float? = null,
        val indent: Float? = null,
        val h1Size: Float? = null,
        val h2Size: Float? = null,
        val columns: Int = 1,
        val sectionBreaks: Boolean = true,
        val headingNumbering: Boolean = false,
        val header: String? = null,
        val footer: String? = null,
        val pageNumbers: Boolean = true,
        val accent: Int? = null,
        val ink: Int? = null,
    )

    data class Result(
        val pageCount: Int,
        val bodyPages: Int,
        val tocEntries: Int,
        val paragraphs: Int,
        val figures: Int,
        val fill: Int,
        val columns: Int,
        val bodySize: Float,
        val margin: Float,
    )

    fun build(target: File, request: Request): Result {
        val blocks = prepare(request)
        require(blocks.any { it.kind != Kind.H1 && it.kind != Kind.H2 && it.text.isNotBlank() }) { "没有可排版的正文" }
        val metrics = metrics(request)

        val layout = layoutBody(blocks, metrics, request.sectionBreaks)
        require(layout.pages.size <= MAX_PAGES) { "文档过长，共 ${layout.pages.size} 页，暂不支持一次重建" }

        val entries = if (request.toc) blocks.mapIndexedNotNull { index, block ->
            when (block.kind) {
                Kind.H1 -> TocEntry(block.text, 1, (layout.headingPage[index] ?: 0) + 1)
                Kind.H2 -> if (request.tocDepth > 1) TocEntry(block.text, 2, (layout.headingPage[index] ?: 0) + 1) else null
                else -> null
            }
        } else emptyList()
        val tocChunks = if (request.toc) tocPages(entries, metrics) else emptyList()

        val document = PdfDocument()
        try {
            var pageNumber = 1
            if (request.cover) {
                drawCover(document, request, metrics)
                pageNumber = 2
            }
            for (chunk in tocChunks) {
                drawToc(document, pageNumber++, chunk, request.tocTitle, metrics)
            }
            val bodyTotal = layout.pages.size
            layout.pages.forEachIndexed { index, page ->
                drawBodyPage(document, pageNumber++, index + 1, bodyTotal, page, request, metrics)
            }
            target.parentFile?.mkdirs()
            target.outputStream().use { document.writeTo(it) }
        } finally {
            runCatching { document.close() }
        }
        return Result(
            pageCount = (if (request.cover) 1 else 0) + tocChunks.size + layout.pages.size,
            bodyPages = layout.pages.size,
            tocEntries = entries.size,
            paragraphs = blocks.count { it.kind == Kind.P },
            figures = request.figures.size,
            fill = (layout.fill * 100f).roundToInt(),
            columns = metrics.columns,
            bodySize = metrics.bodySize,
            margin = metrics.marginH,
        )
    }

    // ---- structure ---------------------------------------------------------

    private enum class Kind { H1, H2, P, FIGURE }

    private data class Block(
        val kind: Kind,
        val text: String,
        val page: Int = 0,
        val top: Float = 0f,
        val figure: Figure? = null,
    )

    private data class TocEntry(val title: String, val level: Int, val page: Int)
    private data class TocLine(val entry: TocEntry)

    private fun prepare(request: Request): List<Block> {
        val source = request.source.pages
        require(source.any { it.blocks.isNotEmpty() || it.images.isNotEmpty() }) { "没有提取到可排版的文字" }

        // A copy this feature produced earlier carries its own cover and contents pages; rebuilding
        // it again must not turn those pages into body text.
        val coverPage = source.firstOrNull { page ->
            page.blocks.any { containsLine(it.text, request.coverLabel) }
        }?.page
        val tocPages = source.filter { it.page != coverPage && isTocPage(it) }.map { it.page }.toSet()

        val all = source.asSequence()
            .filter { it.page != coverPage && it.page !in tocPages }
            .flatMap { page -> page.blocks.asSequence().map { page to it } }
            .map { (page, block) -> Triple(page, block, normalize(block.text)) }
            .filter { it.third.isNotBlank() }
            .toList()
        require(all.isNotEmpty()) { "没有提取到可排版的文字" }

        val bodySize = bodySizeOf(all.map { it.second })
        val repeated = all.groupingBy { it.third }.eachCount()
        val kept = all.filterNot { (page, block, text) ->
            val pageHeight = page.height.coerceAtLeast(1f)
            val inBand = block.bottom <= pageHeight * 0.12f || block.top >= pageHeight * 0.9f
            val runningHeader = inBand && text.length in 2..60 && repeated[text].orZero() >= 3
            runningHeader || pageNumberOnly(text) || tocLine(text)
        }.map { (page, block, text) -> Entry(page, block, text) }
        require(kept.isNotEmpty()) { "没有提取到可排版的文字" }

        // Structure comes from the source itself (font size/weight, numbering patterns). AI section
        // anchors only adjust the level of lines that already exist; they never add or hide text.
        val kinds = kept.map { headingKind(it.block, it.text, bodySize) }.toMutableList()
        if (kinds.none { it != Kind.P }) {
            kept.forEachIndexed { index, entry -> kinds[index] = genericKind(entry.text) }
        }
        applySections(kept, kinds, request.sections)
        val blocks = kept.mapIndexed { index, entry ->
            Block(kinds[index], entry.text, entry.page.page, entry.block.top)
        }.toMutableList()
        if (blocks.none { it.kind == Kind.H1 }) {
            blocks.add(0, Block(Kind.H1, request.title, kept.first().page.page, kept.first().block.top))
        }
        val numbered = if (request.headingNumbering) numberHeadings(blocks) else blocks
        val withFigures = numbered.toMutableList()
        insertFigures(withFigures, request.figures)
        return withFigures
    }

    private class Entry(val page: SourcePage, val block: SourceBlock, val text: String)

    private fun bodySizeOf(blocks: List<SourceBlock>): Float {
        val weight = HashMap<Int, Int>()
        blocks.forEach { block ->
            val size = block.size.takeIf { it in 1f..200f } ?: return@forEach
            val key = (size * 2f).roundToInt()
            weight[key] = (weight[key] ?: 0) + block.text.length.coerceAtLeast(1)
        }
        val key = weight.maxByOrNull { it.value }?.key ?: return 10f
        return key / 2f
    }

    private fun headingKind(block: SourceBlock, text: String, bodySize: Float): Kind {
        if (text.length > 90) return Kind.P
        val strong = headingLevel(text)
        if (strong == 1) return Kind.H1
        if (strong == 2) return Kind.H2
        val ratio = if (bodySize > 0f && block.size > 0f) block.size / bodySize else 1f
        if (ratio >= 1.45f && text.length <= 60) return Kind.H1
        if (ratio >= 1.15f && text.length <= 60) return Kind.H2
        if (block.bold && text.length <= 40 && !endsSentence(text)) return Kind.H2
        return Kind.P
    }

    private fun genericKind(text: String): Kind {
        val t = text.trim()
        if (t.length !in 2..20 || t.any { it in "。！？，；、,.!?;," }) return Kind.P
        if (t.endsWith('：') || t.endsWith(':')) return Kind.P
        if (t.startsWith("•") || t.startsWith("-") || t.startsWith("*")) return Kind.P
        return if (t.length <= 14) Kind.H1 else Kind.H2
    }

    private fun numberHeadings(blocks: List<Block>): List<Block> {
        // Some documents start with level-2 headings before the first chapter; they still belong
        // to the first chapter rather than to a nonexistent chapter 0.
        var h1 = 1
        var h2 = 0
        var seenH1 = false
        return blocks.map { block ->
            when (block.kind) {
                Kind.H1 -> {
                    // The chapter number advances only when a new chapter arrives, so its own
                    // subsections stay as 1.1, 1.2 rather than jumping to 2.x.
                    if (seenH1) h1++
                    seenH1 = true
                    h2 = 0
                    block.copy(text = "$h1. ${stripNumbering(block.text)}")
                }
                Kind.H2 -> { h2++; block.copy(text = "$h1.$h2 ${stripNumbering(block.text)}") }
                else -> block
            }
        }
    }

    // Rebuilding a copy this feature numbered before must not stack "2.1 2.1 ..." on a heading.
    private val numbering = listOf(
        Regex("^\\d{1,2}(?:\\.\\d{1,2}){1,3}\\s+"),
        Regex("^\\d{1,2}\\.\\s+"),
        Regex("^[一二三四五六七八九十]{1,3}\\s*[、.．]\\s*"),
        Regex("^[（(]\\s*[0-9一二三四五六七八九十]{1,3}\\s*[)）]\\s*"),
        Regex("^第\\s*[0-9一二三四五六七八九十百千零〇两]{1,4}\\s*[章节篇部卷回]\\s*"),
    )

    private fun stripNumbering(text: String): String {
        var out = text.trim()
        while (true) {
            val next = numbering.fold(out) { acc, regex -> regex.replaceFirst(acc, "").trim() }
            if (next == out || next.isBlank()) break
            out = next
        }
        return out.ifBlank { text.trim() }
    }

    private fun isTocPage(page: SourcePage): Boolean {
        val lines = page.blocks.map { normalize(it.text) }.filter { it.isNotBlank() }
        if (lines.size < 4) return false
        // Extracted blocks can merge the TOC heading with its first entry, so match the heading as
        // a prefix instead of comparing whole lines.
        val tocWord = Regex("^(?i)(contents|table\\s+of\\s+contents|目录)")
        val titled = lines.take(3).any { tocWord.containsMatchIn(it) }
        val numbers = lines.count { Regex("^\\d{1,4}$").matches(it) }
        if (titled && numbers >= 2) return true
        val leaderLines = lines.count { text ->
            Regex(".*[.．·…]{2,}\\s*\\d{1,4}$").matches(text) ||
                Regex(".*\\s{3,}\\d{1,4}$").matches(text)
        }
        return (numbers + leaderLines) * 10 >= lines.size * 5
    }

    private fun tocLine(text: String): Boolean {
        val t = text.trim()
        if (pageNumberOnly(t)) return false
        if (Regex("^\\d{1,4}$").matches(t)) return true
        if (Regex(".*[.．·…]{2,}\\s*\\d{1,4}$").matches(t)) return true
        return Regex(".*\\s{3,}\\d{1,4}$").matches(t)
    }

    /** Figures go where the source had them: before the first block below them on their page. */
    private fun insertFigures(blocks: MutableList<Block>, figures: List<Figure>) {
        figures.sortedWith(compareBy({ it.page }, { it.top })).take(MAX_FIGURES).forEach { figure ->
            var at = blocks.indexOfFirst {
                it.page > figure.page || (it.page == figure.page && it.top > figure.top + 1f)
            }
            if (at < 0) at = (blocks.indexOfLast { it.page <= figure.page } + 1).coerceIn(0, blocks.size)
            blocks.add(at, Block(Kind.FIGURE, "", figure.page, figure.top, figure))
        }
    }

    private fun Int?.orZero() = this ?: 0

    private fun normalize(text: String): String = text
        // PDF text often uses narrow/figure spaces around numbers; treat them all as spaces.
        .replace(Regex("[\\u00A0\\u2007\\u2009\\u200A\\u202F\\u200B]"), " ")
        .replace(Regex("[\\t\\u0000-\\u001F]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun containsLine(text: String, line: String): Boolean {
        val needle = line.lowercase().filter { it.isLetterOrDigit() }
        return needle.isNotEmpty() && text.lowercase().filter { it.isLetterOrDigit() }.contains(needle)
    }

    private fun pageNumberOnly(text: String): Boolean =
        Regex("^[-—–·\\s]*(第\\s*)?\\d{1,4}\\s*(页)?[-—–·\\s]*$").matches(text) ||
            Regex("^(?i)page\\s+\\d{1,4}(\\s*(of|/)\\s*\\d{1,4})?$").matches(text)

    private fun endsSentence(text: String): Boolean {
        val last = text.lastOrNull() ?: return false
        return last in charArrayOf('。', '！', '？', '；', '，', '、', '.', '!', '?', ';', ',', ':')
    }

    private fun headingLevel(text: String): Int {
        val t = text.trim()
        if (t.length !in 2..40 || endsSentence(t)) return 0
        if (pageNumberOnly(t)) return 0
        if (Regex("^第\\s*[0-9一二三四五六七八九十百千零〇两]{1,4}\\s*节").containsMatchIn(t)) return 2
        if (Regex("^[0-9]{1,2}(\\.[0-9]{1,2})+\\s*\\S").containsMatchIn(t)) return 2
        if (Regex("^（[一二三四五六七八九十]{1,3}）").containsMatchIn(t)) return 2
        if (Regex("^[一二三四五六七八九十]{1,3}\\s*[、.．]\\s*\\S").containsMatchIn(t)) return 2
        if (Regex("^第\\s*[0-9一二三四五六七八九十百千零〇两]{1,4}\\s*[章篇部卷回]").containsMatchIn(t)) return 1
        if (Regex("^(?i)(chapter|part|volume)\\s+[0-9ivxlc]+\\b").containsMatchIn(t)) return 1
        if (t.length <= 28 && Regex("^[0-9]{1,2}\\s*[.、．]\\s*\\S").containsMatchIn(t)) return 1
        return 0
    }

    /** AI sections are advisory: they may promote or demote an existing line, never invent one. */
    private fun applySections(entries: List<Entry>, kinds: MutableList<Kind>, sections: List<Section>) {
        var from = 0
        sections.forEach { section ->
            val title = normalizedAnchor(section.title)
            val start = normalizedAnchor(section.start)
            var index = if (title.length >= 2) entries.indexOfFirstFrom(from) { matchesLine(it.text, title) } else -1
            if (index < 0 && start.length >= 2) {
                index = entries.indexOfFirstFrom(from) { normalizedAnchor(it.text).contains(start) }
            }
            if (index < 0) return@forEach
            if (entries[index].text.length > 90) return@forEach
            kinds[index] = if (section.level <= 1) Kind.H1 else Kind.H2
            from = index + 1
        }
    }

    private fun matchesLine(text: String, title: String): Boolean {
        val line = normalizedAnchor(text)
        return line.isNotEmpty() && (line == title || line.startsWith(title) || title.startsWith(line))
    }

    private inline fun <T> List<T>.indexOfFirstFrom(from: Int, predicate: (T) -> Boolean): Int {
        for (i in from.coerceAtLeast(0) until size) if (predicate(this[i])) return i
        return -1
    }

    private fun normalizedAnchor(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    // ---- metrics -----------------------------------------------------------

    private const val PAGE_W = 595f
    private const val PAGE_H = 842f
    private const val GUTTER = 18f

    private class Metrics(
        val preset: Preset,
        val pageWidth: Float,
        val pageHeight: Float,
        val bodyFace: Typeface,
        val headingFace: Typeface,
        val bodySize: Float,
        val leading: Float,
        val paraGap: Float,
        val marginH: Float,
        val marginTop: Float,
        val marginBottom: Float,
        val indent: Float,
        val h1Size: Float,
        val h2Size: Float,
        val accent: Int,
        val ink: Int,
        val muted: Int,
        val columns: Int,
        val coverStyle: CoverStyle,
        val header: String?,
        val footer: String?,
        val pageNumbers: Boolean,
    ) {
        val contentTop get() = marginTop
        val contentBottom get() = pageHeight - marginBottom
        val contentWidth get() = pageWidth - marginH * 2
        val columnWidth get() =
            (contentWidth - GUTTER * (columns - 1).coerceAtLeast(0)) / columns.coerceAtLeast(1)
        val contentHeight get() = contentBottom - contentTop
    }

    private fun metrics(request: Request): Metrics {
        val base = when (request.preset) {
            Preset.CLASSIC -> Metrics(
                Preset.CLASSIC, PAGE_W, PAGE_H,
                Typeface.create("serif", Typeface.NORMAL), Typeface.create("serif", Typeface.BOLD),
                bodySize = 11.5f, leading = 1.86f, paraGap = 7.5f, marginH = 62f, marginTop = 78f, marginBottom = 68f,
                indent = 23f, h1Size = 20f, h2Size = 13.5f,
                accent = Color.rgb(138, 90, 59), ink = Color.rgb(30, 30, 30), muted = Color.rgb(118, 112, 106),
                columns = 1, coverStyle = CoverStyle.CLASSIC, header = null, footer = null, pageNumbers = true,
            )
            Preset.MODERN -> Metrics(
                Preset.MODERN, PAGE_W, PAGE_H,
                Typeface.create("sans-serif", Typeface.NORMAL), Typeface.create("sans-serif", Typeface.BOLD),
                bodySize = 10.8f, leading = 1.78f, paraGap = 8.5f, marginH = 58f, marginTop = 74f, marginBottom = 62f,
                indent = 21.6f, h1Size = 19f, h2Size = 13f,
                accent = Color.rgb(22, 100, 95), ink = Color.rgb(32, 36, 38), muted = Color.rgb(106, 114, 117),
                columns = 1, coverStyle = CoverStyle.MODERN, header = null, footer = null, pageNumbers = true,
            )
            Preset.COMPACT -> Metrics(
                Preset.COMPACT, PAGE_W, PAGE_H,
                Typeface.create("sans-serif", Typeface.NORMAL), Typeface.create("sans-serif", Typeface.BOLD),
                bodySize = 10f, leading = 1.6f, paraGap = 5f, marginH = 46f, marginTop = 60f, marginBottom = 52f,
                indent = 20f, h1Size = 16f, h2Size = 12f,
                accent = Color.rgb(51, 51, 51), ink = Color.rgb(32, 32, 32), muted = Color.rgb(110, 110, 110),
                columns = 1, coverStyle = CoverStyle.MINIMAL, header = null, footer = null, pageNumbers = true,
            )
        }
        val body = (request.bodySize ?: base.bodySize).coerceIn(6f, 18f)
        val serif = request.font?.trim()?.lowercase()?.let { it == "serif" || it == "宋体" || it == "衬线" }
        val bodyFace = serif?.let { Typeface.create(if (it) "serif" else "sans-serif", Typeface.NORMAL) } ?: base.bodyFace
        val headingFace = serif?.let { Typeface.create(if (it) "serif" else "sans-serif", Typeface.BOLD) } ?: base.headingFace
        val margin = request.margin?.coerceIn(18f, 160f)
        return Metrics(
            preset = base.preset,
            pageWidth = base.pageWidth,
            pageHeight = base.pageHeight,
            bodyFace = bodyFace,
            headingFace = headingFace,
            bodySize = body,
            leading = (request.lineHeight ?: base.leading).coerceIn(1.15f, 2.4f),
            paraGap = (request.paragraphGap ?: base.paraGap).coerceIn(0f, 26f),
            marginH = margin ?: base.marginH,
            marginTop = margin?.let { it + 14f } ?: base.marginTop,
            marginBottom = margin?.let { it + 8f } ?: base.marginBottom,
            indent = (request.indent ?: base.indent).coerceIn(0f, 48f),
            h1Size = (request.h1Size ?: base.h1Size).coerceIn(body * 1.2f, body * 3.2f),
            h2Size = (request.h2Size ?: base.h2Size).coerceIn(body * 1.05f, body * 2f),
            accent = request.accent ?: base.accent,
            ink = request.ink ?: base.ink,
            muted = base.muted,
            columns = request.columns.coerceIn(1, 2),
            coverStyle = request.coverStyle ?: base.coverStyle,
            header = request.header,
            footer = request.footer,
            pageNumbers = request.pageNumbers,
        )
    }

    // ---- layout ------------------------------------------------------------

    private enum class Role { H1, H2, P }

    private class BodyLine(val text: String, val x: Float, val baseline: Float, val role: Role, val rule: Boolean)
    private class BodyFigure(val bitmap: Bitmap, val x: Float, val y: Float, val width: Float, val height: Float)
    private class BodyPage(val lines: MutableList<BodyLine> = mutableListOf(),
                           val figures: MutableList<BodyFigure> = mutableListOf())
    private class Layout(val pages: List<BodyPage>, val headingPage: Map<Int, Int>, val fill: Float)

    private fun layoutBody(blocks: List<Block>, m: Metrics, sectionBreaks: Boolean): Layout {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
        val pages = mutableListOf(BodyPage())
        var page = 0
        var column = 0
        var y = m.contentTop
        val headingPage = HashMap<Int, Int>()

        fun newPage() {
            require(pages.size < MAX_PAGES) { "文档过长，暂不支持一次重建超过 $MAX_PAGES 页" }
            page++
            pages += BodyPage()
            column = 0
            y = m.contentTop
        }

        fun nextColumn() {
            column++
            if (column >= m.columns) {
                newPage()
            } else {
                y = m.contentTop
            }
        }

        fun columnX() = m.marginH + column * (m.columnWidth + GUTTER)

        fun hasContent() = pages[page].lines.isNotEmpty() || pages[page].figures.isNotEmpty()

        blocks.forEachIndexed { index, block ->
            when (block.kind) {
                Kind.H1 -> {
                    if (sectionBreaks && (hasContent() || column != 0)) newPage()
                    paint.textSize = m.h1Size
                    paint.typeface = m.headingFace
                    val lines = wrap(block.text, paint, m.columnWidth)
                    val blockHeight = m.h1Size * 0.5f + lines.size * m.h1Size * 1.42f + m.h1Size * 0.75f
                    if (y + blockHeight > m.contentBottom && hasContent()) newPage()
                    headingPage[index] = page
                    y += m.h1Size * 0.5f
                    lines.forEachIndexed { i, line ->
                        y += m.h1Size * 1.42f
                        pages[page].lines += BodyLine(line, columnX(), y, Role.H1, i == lines.lastIndex)
                    }
                    y += m.h1Size * 0.75f
                }
                Kind.H2 -> {
                    paint.textSize = m.h2Size
                    paint.typeface = m.headingFace
                    val lines = wrap(block.text, paint, m.columnWidth)
                    val need = m.h2Size * 0.7f + lines.size * m.h2Size * 1.45f + m.bodySize * m.leading * 2
                    if (y + need > m.contentBottom && hasContent()) nextColumn()
                    headingPage[index] = page
                    y += m.h2Size * 0.7f
                    lines.forEachIndexed { i, line ->
                        y += m.h2Size * 1.45f
                        pages[page].lines += BodyLine(line, columnX(), y, Role.H2, i == lines.lastIndex)
                    }
                    y += m.h2Size * 0.4f
                }
                Kind.P -> {
                    paint.textSize = m.bodySize
                    paint.typeface = m.bodyFace
                    val lines = wrap(block.text, paint, m.columnWidth - m.indent)
                    var first = true
                    var i = 0
                    while (i < lines.size) {
                        val lineHeight = m.bodySize * m.leading
                        // Keep at least two lines of a paragraph together at the foot of a column.
                        val needed = lineHeight * minOf(lines.size - i, 2)
                        if (y + needed > m.contentBottom) nextColumn()
                        val x = columnX() + if (first) m.indent else 0f
                        y += lineHeight
                        pages[page].lines += BodyLine(lines[i], x, y, Role.P, false)
                        first = false
                        i++
                    }
                    y += m.paraGap
                }
                Kind.FIGURE -> {
                    val figure = block.figure ?: return@forEachIndexed
                    val gap = m.bodySize * 0.9f
                    var width = m.columnWidth * 0.96f
                    var height = width * figure.aspect.coerceIn(0.08f, 3.2f)
                    val ceiling = m.contentHeight * 0.86f
                    if (height > ceiling) {
                        height = ceiling
                        width = height / figure.aspect.coerceIn(0.08f, 3.2f)
                    }
                    if (y + gap + height > m.contentBottom && hasContent()) nextColumn()
                    y += gap * 0.5f
                    val x = columnX() + (m.columnWidth - width) / 2f
                    pages[page].figures += BodyFigure(figure.bitmap, x, y, width, height)
                    y += height + gap
                }
            }
        }

        val fill = if (pages.isEmpty() || m.contentHeight <= 0f) 0f else {
            val perPage = FloatArray(pages.size)
            pages.forEachIndexed { index, bodyPage ->
                val bottomByColumn = FloatArray(m.columns) { m.contentTop }
                bodyPage.lines.forEach { line ->
                    val col = (((line.x - m.marginH) / (m.columnWidth + GUTTER)).roundToInt())
                        .coerceIn(0, m.columns - 1)
                    if (line.baseline > bottomByColumn[col]) bottomByColumn[col] = line.baseline
                }
                bodyPage.figures.forEach { f ->
                    val col = (((f.x + f.width / 2f - m.marginH) / (m.columnWidth + GUTTER)).roundToInt())
                        .coerceIn(0, m.columns - 1)
                    if (f.y + f.height > bottomByColumn[col]) bottomByColumn[col] = f.y + f.height
                }
                perPage[index] = bottomByColumn.sumOf { (it - m.contentTop).toDouble() }.toFloat()
            }
            perPage.sum() / (pages.size * m.columns * m.contentHeight)
        }
        return Layout(pages, headingPage, fill.coerceIn(0f, 1f))
    }

    private fun tocPageCapacity(m: Metrics, hasTitle: Boolean): Int {
        val top = m.contentTop + if (hasTitle) 46f else 0f
        return max(4, ((m.contentBottom - top) / (m.bodySize * 2.0f)).toInt())
    }

    private fun tocPages(entries: List<TocEntry>, m: Metrics): List<List<TocLine>> {
        if (entries.isEmpty()) return emptyList()
        val capacity = tocPageCapacity(m, true)
        return entries.chunked(capacity).map { chunk -> chunk.map(::TocLine) }
    }

    // ---- drawing -----------------------------------------------------------

    private fun drawCover(document: PdfDocument, request: Request, m: Metrics) {
        val info = PdfDocument.PageInfo.Builder(m.pageWidth.toInt(), m.pageHeight.toInt(), 1).create()
        val page = document.startPage(info)
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true; color = m.ink }

        when (m.coverStyle) {
            CoverStyle.MODERN -> {
                canvas.drawRect(0f, 0f, m.pageWidth, 12f, Paint().apply { color = m.accent })
                canvas.drawRect(m.marginH, m.pageHeight - 96f, m.marginH + 34f, m.pageHeight - 93f,
                    Paint().apply { color = m.accent })
            }
            CoverStyle.CLASSIC -> {
                val rule = Paint().apply { color = m.accent; strokeWidth = 1.1f }
                canvas.drawLine(m.marginH, 64f, m.pageWidth - m.marginH, 64f, rule)
                canvas.drawLine(m.marginH, 68f, m.pageWidth - m.marginH, 68f, rule)
                canvas.drawLine(m.marginH, m.pageHeight - 64f, m.pageWidth - m.marginH, m.pageHeight - 64f, rule)
            }
            CoverStyle.BAND -> {
                canvas.drawRect(0f, 0f, m.pageWidth, m.pageHeight * 0.42f,
                    Paint().apply { color = m.accent })
                canvas.drawRect(m.marginH, m.pageHeight - 72f, m.pageWidth - m.marginH, m.pageHeight - 71f,
                    Paint().apply { color = Color.argb(50, 0, 0, 0) })
            }
            CoverStyle.MINIMAL -> {
                canvas.drawRect(m.marginH, m.pageHeight - 70f, m.pageWidth - m.marginH, m.pageHeight - 69f,
                    Paint().apply { color = Color.argb(60, 0, 0, 0) })
            }
        }

        val onBand = m.coverStyle == CoverStyle.BAND
        paint.color = if (onBand) Color.argb(210, 255, 255, 255) else m.muted
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(m.bodyFace, Typeface.NORMAL)
        canvas.drawText(request.coverLabel.uppercase(), m.marginH, 112f, paint)

        paint.color = if (onBand) Color.WHITE else m.ink
        paint.typeface = m.headingFace
        paint.textSize = if (m.coverStyle == CoverStyle.BAND) 34f else 32f
        var y = if (onBand) m.pageHeight * 0.2f else 208f
        val titleLines = wrap(request.title.ifBlank { "未命名文档" }, paint, m.contentWidth * 0.94f)
        titleLines.take(4).forEach { line ->
            canvas.drawText(line, m.marginH, y, paint)
            y += 44f
        }
        if (request.subtitle.isNotBlank()) {
            paint.typeface = m.bodyFace
            paint.textSize = 13.5f
            paint.color = if (onBand && y < m.pageHeight * 0.42f) Color.argb(230, 255, 255, 255) else m.muted
            y += 6f
            wrap(request.subtitle, paint, m.contentWidth * 0.9f).take(2).forEach { line ->
                canvas.drawText(line, m.marginH, y, paint)
                y += 22f
            }
        }
        y += 12f
        if (!onBand) {
            canvas.drawLine(m.marginH, y, m.marginH + 56f, y, Paint().apply { color = m.accent; strokeWidth = 2.2f })
        }
        y += 34f

        if (request.description.isNotBlank()) {
            paint.typeface = m.bodyFace
            paint.textSize = m.bodySize
            paint.color = m.ink
            val bodyPaint = Paint(paint)
            val lineHeight = m.bodySize * 1.72f
            wrap(request.description, bodyPaint, m.contentWidth * 0.86f)
                .takeWhile { y + lineHeight <= m.pageHeight - 132f }
                .forEach { line ->
                    y += lineHeight
                    canvas.drawText(line, m.marginH, y, bodyPaint)
                }
        }

        paint.typeface = m.bodyFace
        paint.textSize = 9f
        paint.color = m.muted
        canvas.drawText(request.note, m.marginH, m.pageHeight - 44f, paint)
        document.finishPage(page)
    }

    private fun drawToc(document: PdfDocument, pageNumber: Int, lines: List<TocLine>, title: String, m: Metrics) {
        val info = PdfDocument.PageInfo.Builder(m.pageWidth.toInt(), m.pageHeight.toInt(), pageNumber).create()
        val page = document.startPage(info)
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)

        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            color = m.ink
            textSize = 24f
            typeface = m.headingFace
        }
        canvas.drawText(title, m.marginH, m.contentTop + 14f, headingPaint)
        canvas.drawLine(m.marginH, m.contentTop + 26f, m.pageWidth - m.marginH, m.contentTop + 26f,
            Paint().apply { color = m.accent; strokeWidth = 1.2f })

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            color = m.ink
            typeface = m.bodyFace
        }
        val numberPaint = Paint(titlePaint).apply {
            textAlign = Paint.Align.RIGHT
            color = m.muted
        }
        val dotPaint = Paint().apply {
            color = Color.argb(90, Color.red(m.muted), Color.green(m.muted), Color.blue(m.muted))
            strokeWidth = 1.1f
            pathEffect = DashPathEffect(floatArrayOf(1.2f, 4f), 0f)
        }
        var y = m.contentTop + 60f
        lines.forEach { line ->
            val entry = line.entry
            val indent = if (entry.level > 1) 18f else 0f
            val size = if (entry.level > 1) m.bodySize - 0.6f else m.bodySize + 0.6f
            titlePaint.textSize = size
            titlePaint.typeface = if (entry.level == 1) m.headingFace else m.bodyFace
            numberPaint.textSize = size - 0.4f
            val number = entry.page.toString()
            val numberWidth = numberPaint.measureText(number)
            val titleWidth = m.contentWidth - indent - numberWidth - 26f
            val shown = ellipsize(entry.title, titlePaint, titleWidth)
            val x = m.marginH + indent
            canvas.drawText(shown, x, y, titlePaint)
            val from = x + titlePaint.measureText(shown) + 6f
            val to = m.pageWidth - m.marginH - numberWidth - 8f
            if (to > from + 8f) canvas.drawLine(from, y - 2.5f, to, y - 2.5f, dotPaint)
            canvas.drawText(number, m.pageWidth - m.marginH, y, numberPaint)
            y += m.bodySize * 2.02f
        }
        document.finishPage(page)
    }

    private fun drawBodyPage(
        document: PdfDocument,
        pageNumber: Int,
        bodyNumber: Int,
        bodyTotal: Int,
        bodyPage: BodyPage,
        request: Request,
        m: Metrics,
    ) {
        val info = PdfDocument.PageInfo.Builder(m.pageWidth.toInt(), m.pageHeight.toInt(), pageNumber).create()
        val page = document.startPage(info)
        val canvas = page.canvas
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }

        val header = template(m.header ?: request.title, bodyNumber, bodyTotal)
        if (header.isNotBlank()) {
            paint.typeface = m.bodyFace
            paint.textSize = 8f
            paint.color = m.muted
            val shown = ellipsize(header, paint, m.contentWidth * 0.8f)
            val baseline = (m.marginTop * 0.45f).coerceAtLeast(18f)
            canvas.drawText(shown, m.marginH, baseline, paint)
            canvas.drawLine(m.marginH, baseline + 6f, m.pageWidth - m.marginH, baseline + 6f,
                Paint().apply { color = Color.argb(28, 0, 0, 0); strokeWidth = 0.8f })
        }

        bodyPage.lines.forEach { line ->
            when (line.role) {
                Role.H1 -> {
                    paint.typeface = m.headingFace
                    paint.textSize = m.h1Size
                    paint.color = if (m.preset == Preset.MODERN) m.accent else m.ink
                    canvas.drawText(line.text, line.x, line.baseline, paint)
                    if (line.rule) {
                        val ruleY = line.baseline + 9f
                        if (m.preset == Preset.CLASSIC) {
                            canvas.drawLine(line.x, ruleY, line.x + m.columnWidth, ruleY,
                                Paint().apply { color = Color.argb(70, 0, 0, 0); strokeWidth = 0.9f })
                        } else {
                            canvas.drawLine(line.x, ruleY, line.x + 42f, ruleY,
                                Paint().apply { color = m.accent; strokeWidth = 2.2f })
                        }
                    }
                }
                Role.H2 -> {
                    paint.typeface = m.headingFace
                    paint.textSize = m.h2Size
                    paint.color = m.ink
                    canvas.drawText(line.text, line.x, line.baseline, paint)
                }
                Role.P -> {
                    paint.typeface = m.bodyFace
                    paint.textSize = m.bodySize
                    paint.color = m.ink
                    canvas.drawText(line.text, line.x, line.baseline, paint)
                }
            }
        }

        bodyPage.figures.forEach { figure ->
            canvas.drawBitmap(figure.bitmap, null,
                RectF(figure.x, figure.y, figure.x + figure.width, figure.y + figure.height), paint)
        }

        val footer = template(
            m.footer ?: if (m.pageNumbers) "<<1>>" else "",
            bodyNumber, bodyTotal,
        )
        if (footer.isNotBlank()) {
            paint.typeface = m.bodyFace
            paint.textSize = 9f
            paint.color = m.muted
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(footer, m.pageWidth / 2f, m.pageHeight - 34f, paint)
            paint.textAlign = Paint.Align.LEFT
        }
        document.finishPage(page)
    }

    private fun template(text: String, page: Int, total: Int): String =
        text.replace("<<1>>", page.toString()).replace("<<n>>", total.toString())

    // ---- text --------------------------------------------------------------

    private val noLineStart = "，。、；：！？）】》」』”’,.;:!?)]}".toSet()

    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val out = mutableListOf<String>()
        val line = StringBuilder()
        var used = 0f
        var word = StringBuilder()

        fun flushLine() {
            val value = line.toString().trimEnd()
            if (value.isNotEmpty()) out += value
            line.setLength(0)
            used = 0f
        }

        fun addToken(token: String) {
            if (line.isEmpty() && token == " ") return
            val tokenWidth = paint.measureText(token)
            if (used + tokenWidth > width && line.isNotEmpty() && token != " ") {
                flushLine()
                if (token == " ") return
            }
            line.append(token)
            used += tokenWidth
        }

        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            val chunk = text.substring(i, i + count)
            i += count
            when {
                chunk == "\n" || chunk == "\r" -> { flushLine(); continue }
                chunk == " " || chunk == "\u00A0" -> {
                    if (word.isNotEmpty()) { addToken(word.toString()); word = StringBuilder() }
                    addToken(" ")
                }
                isWide(cp) -> {
                    if (word.isNotEmpty()) { addToken(word.toString()); word = StringBuilder() }
                    addToken(chunk)
                }
                else -> word.append(chunk)
            }
        }
        if (word.isNotEmpty()) addToken(word.toString())
        flushLine()

        for (k in 1 until out.size) {
            val next = out[k]
            if (next.isNotEmpty() && next[0] in noLineStart && out[k - 1].length > 1) {
                out[k] = out[k - 1].last() + next
                out[k - 1] = out[k - 1].dropLast(1)
            }
        }
        return out.filter { it.isNotBlank() }
    }

    private fun isWide(codePoint: Int): Boolean =
        codePoint >= 0x2E80 || (codePoint in 0x2000..0x206F)

    private fun ellipsize(text: String, paint: Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        var cut = text
        while (cut.isNotEmpty() && paint.measureText(cut + "…") > width) cut = cut.dropLast(1)
        return cut.trimEnd() + "…"
    }
}
