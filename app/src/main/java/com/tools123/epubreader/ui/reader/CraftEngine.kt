package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.document.BookFormat

enum class CraftEngine(val format: BookFormat, val asset: String, val label: String, val mime: String) {
    GRID(BookFormat.XLSX, "gridcraft", "表格阅读", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    WORD(BookFormat.DOCX, "wordcraft", "文档阅读", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    DECK(BookFormat.PPTX, "deckcraft", "演示文稿", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    PDF(BookFormat.PDF, "pdfcraft", "PDF 阅读", "application/pdf");
    val extension: String get() = format.storageExtension
    fun mimeFor(format: BookFormat?): String = when (format) {
        BookFormat.CSV -> "text/csv"
        BookFormat.DOC -> "application/msword"
        BookFormat.MARKDOWN -> "text/markdown"
        else -> mime
    }

    companion object {
        fun forFormat(format: BookFormat?): CraftEngine? = when (format) {
            BookFormat.CSV -> GRID
            BookFormat.DOC, BookFormat.MARKDOWN -> WORD
            else -> entries.firstOrNull { it.format == format }
        }
    }
}
