package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.document.office.OfficeZip
import java.io.File
import java.util.zip.ZipFile

object PptxDocumentConverter {

    fun convert(source: File): ParsedContent {
        val slides = readSlides(source)
        if (slides.isEmpty() || slides.all { it.isBlank() }) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        val blocks = mutableListOf<SourceBlock>()
        slides.forEachIndexed { index, text ->
            blocks += DocumentBlocks.heading(1, "Slide ${index + 1}")
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                blocks += DocumentBlocks.text(line)
            }
        }
        return ParsedContent(title = null, author = null, language = null, blocks = blocks)
    }

    internal fun visitSlideText(source: File, visit: (Int, Boolean, String) -> Unit) {
        ZipFile(source).use { zip ->
            com.tools123.epubreader.data.document.office.PptxLayout.slideParts(zip).forEachIndexed { index, part ->
                fun paragraphs(root: com.tools123.epubreader.data.document.office.XmlElem, notes: Boolean) {
                    for (p in root.getElementsByTag("a:p")) {
                        val text = buildString {
                            for (run in p.getAllElements()) when (run.tagName()) {
                                "a:t" -> append(run.ownText ?: "")
                                "a:br" -> append('\n')
                            }
                        }.trim()
                        if (text.isNotEmpty()) visit(index + 1, notes, text)
                    }
                }
                OfficeZip.parse(zip, part)?.let { paragraphs(it, false) }
                val relPart = part.substringBeforeLast('/') + "/_rels/" + part.substringAfterLast('/') + ".rels"
                val rel = OfficeZip.parse(zip, relPart)?.getElementsByTag("Relationship")?.firstOrNull {
                    it.attr("Type").endsWith("/notesSlide") && !it.attr("TargetMode").equals("External", true)
                }
                val target = rel?.let { OfficeZip.resolve(part, it.attr("Target")) }
                if (target != null) OfficeZip.parse(zip, target)?.getElementsByTag("p:sp")?.forEach { shape ->
                    val placeholder = shape.getElementsByTag("p:ph").firstOrNull()
                    if (placeholder == null || placeholder.attr("type") == "body") paragraphs(shape, true)
                }
            }
        }
    }

    fun readSlides(source: File): List<String> {
        val zip = try {
            ZipFile(source)
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_pptx_unreadable), e)
        }
        try {
            val names = com.tools123.epubreader.data.document.office.PptxLayout.slideParts(zip)
            if (names.isEmpty()) throw LocalizedException(text(R.string.error_pptx_unreadable))
            return names.map { name ->
                val slide = OfficeZip.parse(zip, name) ?: return@map ""
                val runs = slide.getElementsByTag("a:t").ifEmpty { slide.getElementsByTag("t") }
                runs.joinToString("\n") { it.text() }.trim()
            }
        } finally {
            runCatching { zip.close() }
        }
    }
}
