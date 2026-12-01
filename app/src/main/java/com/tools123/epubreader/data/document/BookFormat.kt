package com.tools123.epubreader.data.document

import com.tools123.epubreader.R

enum class BookFormat(val storageExtension: String, val labelRes: Int) {
    ZIP("zip", R.string.format_zip),
    EPUB("epub", R.string.format_epub),
    MOBI("mobi", R.string.format_mobi),
    AZW3("azw3", R.string.format_azw3),
    PDF("pdf", R.string.format_pdf),
    DOC("doc", R.string.format_doc),
    DOCX("docx", R.string.format_docx),
    CSV("csv", R.string.format_csv),
    XLSX("xlsx", R.string.format_xlsx),
    PPTX("pptx", R.string.format_pptx),
    HTML("html", R.string.format_html),
    TXT("txt", R.string.format_txt),
    MARKDOWN("md", R.string.format_markdown),
    JSON("json", R.string.format_json);

    val isEbook: Boolean get() = this == EPUB || this == MOBI || this == AZW3

    /** Full-book translation requires extractable chapter text, not rendered page images. */
    val supportsFullTranslation: Boolean
        get() = this != PDF && this != MARKDOWN && this != JSON && !usesOfficeViewer

    val isWordDocument: Boolean get() = this == DOC || this == DOCX

    val usesOfficeViewer: Boolean
        get() = isWordDocument || this == CSV || this == XLSX || this == PPTX
}

object BookFormats {

    private val BY_EXTENSION = mapOf(
        "epub" to BookFormat.EPUB,
        "mobi" to BookFormat.MOBI,
        "azw3" to BookFormat.AZW3,
        "kf8" to BookFormat.AZW3,
        "zip" to BookFormat.ZIP,
        "pdf" to BookFormat.PDF,
        "doc" to BookFormat.DOC,
        "docx" to BookFormat.DOCX,
        "csv" to BookFormat.CSV,
        "xlsx" to BookFormat.XLSX,
        "pptx" to BookFormat.PPTX,
        "htm" to BookFormat.HTML,
        "html" to BookFormat.HTML,
        "xhtml" to BookFormat.HTML,
        "txt" to BookFormat.TXT,
        "text" to BookFormat.TXT,
        "md" to BookFormat.MARKDOWN,
        "markdown" to BookFormat.MARKDOWN,
        "mdown" to BookFormat.MARKDOWN,
        "json" to BookFormat.JSON,
    )

    val PICKER_MIME_TYPES = listOf(
        "application/epub+zip",
        "application/zip",
        "application/x-zip-compressed",
        "application/x-mobipocket-ebook",
        "application/vnd.amazon.ebook",
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "text/csv",
        "text/plain",
        "text/markdown",
        "text/html",
        "application/xhtml+xml",
        "application/json",
        "application/octet-stream",
    )

    fun fromFileName(name: String): BookFormat? {
        val extension = name.substringAfterLast('.', "").lowercase().trim()
        return BY_EXTENSION[extension]
    }

    fun sourceName(format: BookFormat): String = "book.${format.storageExtension}"

    fun detect(name: String, head: ByteArray): BookFormat? {
        fromFileName(name)?.let { return it }
        return sniff(head)
    }

    internal fun sniff(head: ByteArray): BookFormat? {
        val text = head.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\n', '\r')
        return when {
            head.startsWith("%PDF-".toByteArray(Charsets.US_ASCII)) -> BookFormat.PDF
            head.startsWith("PK\u0003\u0004".toByteArray(Charsets.ISO_8859_1)) -> when {
                String(head, Charsets.ISO_8859_1).contains("word/document.xml") -> BookFormat.DOCX
                String(head, Charsets.ISO_8859_1).contains("xl/workbook.xml") -> BookFormat.XLSX
                String(head, Charsets.ISO_8859_1).contains("ppt/presentation.xml") -> BookFormat.PPTX
                else -> null
            }
            text.startsWith("<!DOCTYPE html", ignoreCase = true) ||
                text.startsWith("<html", ignoreCase = true) ||
                text.startsWith("<!DOCTYPE xhtml", ignoreCase = true) -> BookFormat.HTML
            text.startsWith("{") || text.startsWith("[") -> BookFormat.JSON
            else -> null
        }
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}
