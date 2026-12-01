package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.document.office.OfficeZip
import com.tools123.epubreader.data.document.office.XmlElem
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipEntry

object DocxDocumentConverter {

    fun convert(source: File, extractedDir: File, includeImages: Boolean = true): ParsedContent {
        val zip = try {
            ZipFile(source)
        } catch (e: Exception) {
            throw LocalizedException(text(R.string.error_docx_unreadable), e)
        }
        try {
            val document = OfficeZip.parse(zip, "word/document.xml")
                ?: throw LocalizedException(text(R.string.error_docx_no_document))
            val relationships = readRelationships(zip.readEntry("word/_rels/document.xml.rels").orEmpty())
            val images = if (includeImages) copyImages(zip, relationships, File(extractedDir, "media")) else emptyMap()

            val body = findDescendant(document, "w:body")
                ?: throw LocalizedException(text(R.string.error_docx_no_document))

            val metadata = readCoreProperties(zip.readEntry("docProps/core.xml"))
            return ParsedContent(
                title = metadata.first,
                author = metadata.second,
                language = metadata.third,
                blocks = readBody(body, images),
            )
        } finally {
            runCatching { zip.close() }
        }
    }

    private fun readBody(body: XmlElem, images: Map<String, String>): List<SourceBlock> {
        val blocks = mutableListOf<SourceBlock>()
        for (child in body.children()) {
            when (child.tagName()) {
                "w:p" -> paragraphBlock(child, images)?.let { blocks += it }
                "w:tbl" -> tableBlock(child, images)?.let { blocks += it }
                "w:sectPr", "w:bookmarkStart", "w:bookmarkEnd", "w:commentRangeStart",
                "w:commentRangeEnd" -> Unit
                else -> {
                    val content = findDescendant(child, "w:sdtContent")
                    when {
                        content != null -> blocks += readBody(content, images)
                        anyText(child) -> paragraphBlock(child, images)?.let { blocks += it }
                    }
                }
            }
        }
        return blocks
    }

    private fun paragraphBlock(element: XmlElem, images: Map<String, String>): SourceBlock? {
        val level = headingLevel(styleOf(element))
        val listed = findDescendant(element, "w:numPr") != null
        val text = collectText(element).trim()
        val pictures = imageSources(element, images)
        if (text.isBlank() && pictures.isEmpty()) return null

        if (level != null && pictures.isEmpty()) {
            return SourceBlock(
                headingLevel = level,
                html = "<h$level>${DocumentBlocks.escape(text)}</h$level>",
                headingText = text,
            )
        }
        val body = buildString {
            append(DocumentBlocks.escape(text).replace("\n", "<br/>"))
            pictures.forEach { append("<img src=\"$it\"/>") }
        }
        val tag = if (listed) "li" else "p"
        return DocumentBlocks.paragraph("<$tag>$body</$tag>")
    }

    private fun tableBlock(table: XmlElem, images: Map<String, String>): SourceBlock? {
        val rows = table.children().filter { it.tagName() == "w:tr" }
        if (rows.isEmpty()) return null
        val cellsPerRow = rows.map { row -> row.children().count { it.tagName() == "w:tc" } }
        val width = cellsPerRow.maxOrNull() ?: 0
        if (width <= 0) return null
        val html = buildString {
            append("<table>")
            rows.forEachIndexed { index, row ->
                append("<tr>")
                val cells = row.children().filter { it.tagName() == "w:tc" }
                for (column in 0 until width) {
                    val cell = cells.getOrNull(column)
                    val text = cell?.let { cellText(it) }.orEmpty()
                    val tag = if (index == 0 && hasHeaderFlag(rows.first())) "th" else "td"
                    append("<$tag>${DocumentBlocks.escape(text)}</$tag>")
                }
                append("</tr>")
            }
            append("</table>")
        }
        return DocumentBlocks.paragraph(html)
    }

    private fun hasHeaderFlag(row: XmlElem): Boolean = findDescendant(row, "w:tblHeader") != null

    private fun cellText(cell: XmlElem): String =
        cell.getAllElements()
            .filter { it.tagName() == "w:p" }
            .map { collectText(it).trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { collectText(cell).trim() }

    private val HEADING_STYLE = Regex("^(?:heading|h|title)\\s*(\\d*)$", RegexOption.IGNORE_CASE)

    private fun styleOf(paragraph: XmlElem): String {
        val style = findDescendant(paragraph, "w:pStyle") ?: return ""
        return style.attr("w:val")
    }

    private fun headingLevel(style: String): Int? {
        val match = HEADING_STYLE.find(style.trim()) ?: return null
        val digits = match.groupValues[1].toIntOrNull()
        return (digits ?: 1).coerceIn(1, 6)
    }

    private fun collectText(element: XmlElem): String = buildString {
        for (descendant in element.getAllElements()) {
            when (descendant.tagName()) {
                "w:t" -> append(descendant.wholeText())
                "w:tab" -> append(' ')
                "w:br", "w:cr" -> append('\n')
                "w:instrText", "w:delText" -> Unit
                else -> Unit
            }
        }
    }

    private fun anyText(element: XmlElem): Boolean =
        element.getAllElements().any { it.tagName() == "w:t" && it.wholeText().isNotBlank() }

    private fun imageSources(paragraph: XmlElem, images: Map<String, String>): List<String> =
        paragraph.getAllElements()
            .filter { it.tagName() == "a:blip" || it.tagName() == "v:imagedata" }
            .mapNotNull { images[it.attr("r:embed").ifBlank { it.attr("r:id") }] }

    private fun copyImages(
        zip: ZipFile,
        relationships: List<Relationship>,
        mediaDir: File,
    ): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (relationship in relationships.filter { it.type.endsWith("/image") }) {
            val entryName = resolveInside("word/", relationship.target) ?: continue
            val entry = zip.getEntry(entryName) ?: continue
            val name = entryName.substringAfterLast('/')
            if (name.isBlank()) continue
            val saved = File(mediaDir, name)
            runCatching {
                mediaDir.mkdirs()
                zip.getInputStream(entry).use { input -> saved.outputStream().use { input.copyTo(it) } }
            }.onSuccess {
                out[relationship.id] = "../media/$name"
            }
        }
        return out
    }

    private data class Relationship(val id: String, val type: String, val target: String)

    private fun readRelationships(xml: String): List<Relationship> {
        if (xml.isBlank()) return emptyList()
        val parsed = OfficeZip.xml(xml)
        return parsed.getAllElements()
            .filter { it.tagName() == "Relationship" }
            .map { Relationship(it.attr("Id"), it.attr("Type"), it.attr("Target")) }
            .filter { it.id.isNotBlank() && it.target.isNotBlank() }
    }

    private fun readCoreProperties(coreXml: String?): Triple<String?, String?, String?> {
        if (coreXml.isNullOrBlank()) return Triple(null, null, null)
        val parsed = OfficeZip.xml(coreXml)
        fun value(name: String): String? = parsed.getAllElements()
            .firstOrNull { it.tagName() == name }
            ?.wholeText()?.trim()?.takeIf { it.isNotBlank() }
        return Triple(value("dc:title"), value("dc:creator"), value("dc:language"))
    }

    private fun ZipFile.readEntry(name: String): String? {
        val entry: ZipEntry = getEntry(name) ?: return null
        return runCatching { getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
    }

    private fun resolveInside(prefix: String, target: String): String? {
        val cleaned = target.removePrefix("./").replace('\\', '/')
        if (cleaned.isBlank() || cleaned.contains(":") || cleaned.startsWith("/")) return null
        val parts = (prefix + cleaned).split('/')
        val stack = mutableListOf<String>()
        for (part in parts) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isEmpty()) return null else stack.removeAt(stack.size - 1)
                else -> stack += part
            }
        }
        return stack.joinToString("/")
    }

    private fun findDescendant(root: XmlElem, tagName: String): XmlElem? {
        for (child in root.children()) {
            if (child.tagName() == tagName) return child
            val found = findDescendant(child, tagName)
            if (found != null) return found
        }
        return null
    }
}
