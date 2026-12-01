package com.tools123.epubreader.data.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tools123.epubreader.R
import com.tools123.epubreader.core.ContentLanguage
import com.tools123.epubreader.core.ScriptCount
import com.tools123.epubreader.data.epub.EpubWriter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID

/** Reflow the PDF text layer in reading order, including copies produced by ChinesePdfOcr. */
internal object PdfToEpub {
    private data class Line(val text: String, val x: Float, val end: Float, val y: Float, val height: Float, val fraction: Float)
    private val chapter = Regex("""^(?:第[零〇一二三四五六七八九十百千万两0-9]+[章节部篇卷]|chapter\s+(?:\d+|[ivxlcdm]+)\b).*""", RegexOption.IGNORE_CASE)
    private val pageNumber = Regex("""^[-—–\s]*\d{1,5}[-—–\s]*$""")
    private val hanSpace = Regex("""(?<=\p{IsHan})\s+(?=\p{IsHan})""")

    suspend fun write(context: Context, source: File, target: File, title: String, progress: (PdfProgress) -> Unit = {}) {
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "epub-figures-").toFile()
        try {
            android.os.ParcelFileDescriptor.open(source, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use { renderer ->
                    convert(context, source, target, title, renderer, directory, progress)
                }
            }
        } finally { directory.deleteRecursively() }
    }

    private suspend fun convert(context: Context, source: File, target: File, title: String,
        renderer: android.graphics.pdf.PdfRenderer, directory: File, progress: (PdfProgress) -> Unit) {
        val job = currentCoroutineContext()
        PDFBoxResourceLoader.init(context)
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val pages = List(doc.numberOfPages) { mutableListOf<Line>() }
            object : PDFTextStripper() {
                override fun startPage(page: PDPage) {
                    job.ensureActive()
                    progress(PdfProgress(R.string.pdf_stage_extract, currentPageNo - 1, pages.size))
                    super.startPage(page)
                }

                override fun writeString(text: String, positions: MutableList<TextPosition>) {
                    val first = positions.firstOrNull() ?: return
                    val last = positions.last()
                    val value = text.trim().replace(hanSpace, "")
                    if (value.isEmpty()) return
                    val lines = pages[currentPageNo - 1]
                    val prior = lines.lastOrNull()
                    val y = first.yDirAdj
                    val x = first.xDirAdj
                    val height = first.heightDir.coerceAtLeast(1f)
                    val end = last.xDirAdj + last.widthDirAdj
                    if (prior != null && kotlin.math.abs(prior.y - y) < height * 0.4f && x >= prior.x && x - prior.end < height * 2) {
                        lines[lines.lastIndex] = prior.copy(text = join(prior.text, value), end = end)
                    } else lines.add(Line(value, x, end, y, height, y / first.pageHeight.coerceAtLeast(1f)))
                }
            }.apply { sortByPosition = true }.getText(doc)

            // Identify running heads by repeated position and text across distinct pages.
            fun marginal(lines: List<Line>) = listOfNotNull(
                lines.firstOrNull()?.takeIf { it.fraction < .13f },
                lines.lastOrNull()?.takeIf { it.fraction > .87f },
            )
            val repeated = pages.flatMap { marginal(it).map(Line::text).distinct() }
                .groupingBy { it }.eachCount().filterValues { it >= 3 }.keys
            require(pages.any { it.isNotEmpty() }) { context.getString(R.string.pdf_epub_needs_text) }
            val images = mutableListOf<EpubWriter.FileImage>()
            val chapters = mutableListOf<EpubWriter.Chapter>()
            var heading = title
            val paragraphs = mutableListOf<EpubWriter.Paragraph>()
            var paragraph = StringBuilder()
            fun flush() {
                if (paragraph.isNotEmpty()) paragraphs.add(EpubWriter.Paragraph(paragraph.toString()))
                paragraph = StringBuilder()
            }
            fun finish() {
                flush()
                if (paragraphs.isNotEmpty()) chapters.add(EpubWriter.Chapter(heading, paragraphs.toList()))
                paragraphs.clear()
            }
            for ((pageIndex, page) in pages.withIndex()) {
                job.ensureActive()
                if (pageIndex == 0) progress(PdfProgress(R.string.pdf_stage_reflow, 0, pages.size))
                val margin = marginal(page)
                val pdfPage = doc.getPage(pageIndex)
                val box = pdfPage.cropBox
                val sideways = Math.floorMod(pdfPage.rotation, 180) == 90
                val w = if (sideways) box.height else box.width
                val h = if (sideways) box.width else box.height
                val figures = renderer.openPage(pageIndex).use { rendered ->
                    PdfFigures.extract(rendered, pageIndex + 1, page.map { line ->
                        android.graphics.RectF((line.x - line.height * .4f) / w, (line.y - line.height * 1.65f) / h,
                            (line.end + line.height * .4f) / w, (line.y + line.height * .55f) / h)
                    }, directory)
                }
                var figureIndex = 0
                fun insertThrough(y: Float) {
                    while (figureIndex < figures.size && figures[figureIndex].bounds.top <= y) {
                        flush()
                        val figure = figures[figureIndex++]
                        images += figure.image
                        paragraphs.add(EpubWriter.Paragraph("", imageHref = figure.image.href))
                    }
                }
                val lines = page.filterNot { line ->
                    figures.any { f -> f.bounds.contains((line.x + line.end) / (2 * w), (line.y - .4f * line.height) / h) &&
                        line.x / w >= f.bounds.left - .005f && line.end / w <= f.bounds.right + .005f }
                }.filterNot { it in margin && (it.text in repeated || pageNumber.matches(it.text)) }
                if (lines.isEmpty()) {
                    insertThrough(1f)
                    progress(PdfProgress(R.string.pdf_stage_reflow, pageIndex + 1, pages.size))
                    continue
                }
                val left = lines.map { it.x }.sorted()[lines.size / 4]
                val right = lines.map { it.end }.sorted()[lines.size * 3 / 4]
                val gaps = lines.zipWithNext { a, b -> b.y - a.y }.filter { it > 0 }.sorted()
                val pitch = gaps.getOrNull(gaps.size / 2) ?: lines.first().height * 1.5f
                val contentsPage = lines.count { it.text.length < 20 } > lines.size * 3 / 4 ||
                    lines.count { it.text.contains("··") || it.text.contains("...") } >= 3
                var previous: Line? = null
                for (line in lines) {
                    insertThrough(line.y / h)
                    if (!contentsPage && line.fraction > .12f && line.text.length <= 60 && chapter.matches(line.text)) {
                        finish()
                        heading = line.text
                        continue
                    }
                    val last = previous
                    if (line.x > left + line.height || (last != null && (line.y - last.y > pitch * 1.6f || last.end < right - last.height * 2))) flush()
                    if (paragraph.isNotEmpty() && needsSpace(paragraph.last(), line.text.first())) paragraph.append(' ')
                    paragraph.append(line.text)
                    previous = line
                }
                insertThrough(1f)
                if (lines.last().end < right - lines.last().height * 2 || paragraph.lastOrNull() in "。！？.!?".toSet()) flush()
                progress(PdfProgress(R.string.pdf_stage_reflow, pageIndex + 1, pages.size))
                // Bound individual spine items in documents with no usable chapter headings.
                if (paragraphs.sumOf { it.text.length } + paragraph.length > 24_000) {
                    finish()
                    heading = context.getString(R.string.search_page_number, pageIndex + 2)
                }
            }
            finish()
            require(chapters.isNotEmpty()) { context.getString(R.string.pdf_epub_needs_text) }
            val sample = chapters.asSequence().flatMap { it.paragraphs.asSequence() }.take(80).joinToString("") { it.text }.take(10000)
            val counts = ScriptCount.of(sample)
            val language = ContentLanguage.tag(doc.documentCatalog.language) ?: when {
                counts.kana > 4 -> "ja"
                counts.hangul > 4 -> "ko"
                counts.han > counts.letters / 2 -> if (counts.traditional > counts.simplified) "zh-Hant" else "zh-Hans"
                else -> "und"
            }
            val book = EpubWriter.Book("urn:uuid:" + UUID.randomUUID(), title, doc.documentInformation.author, language, chapters = chapters, images = images)
            writePdfExport(target, R.string.pdf_stage_package, progress) { EpubWriter.write(book, it) }
        }
    }

    private fun join(a: String, b: String) = if (needsSpace(a.last(), b.first())) "$a $b" else a + b
    private fun needsSpace(a: Char, b: Char): Boolean {
        fun cjk(c: Char) = c.code in 0x2e80..0x9fff || c.code in 0xac00..0xd7af || c.code in 0xff00..0xffef
        return !cjk(a) && !cjk(b) && a != '-' && b !in ",.;:!?)]"
    }
}
