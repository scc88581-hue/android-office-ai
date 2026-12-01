package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.text
import java.io.File

object DocumentConverter {

    private const val MAX_TEXT_BYTES = 12L * 1024 * 1024

    fun convert(
        format: BookFormat,
        source: File,
        extractedDir: File,
        uiText: UiText,
        fallbackTitle: String? = null,
    ): ConvertedDocument {
        val fallbackTitle = fallbackTitle?.trim()?.ifBlank { null }
            ?: source.nameWithoutExtension.trim().ifBlank {
                uiText.get(R.string.book_untitled)
            }

        val parsed = when (format) {
            BookFormat.TXT, BookFormat.MARKDOWN, BookFormat.HTML, BookFormat.JSON -> {
                if (source.length() > MAX_TEXT_BYTES) {
                    throw LocalizedException(text(R.string.error_document_too_large, format.storageExtension.uppercase()))
                }
                val text = SourceTextCodec.decode(source.readBytes(), allowDeclaration = format == BookFormat.HTML)
                when (format) {
                    BookFormat.TXT -> ParsedContent(null, null, null, TextDocumentConverter.convert(text))
                    // Search/import compatibility only. The dedicated open-source viewer
                    // reads and renders the original Markdown; do not parse it here.
                    BookFormat.MARKDOWN -> ParsedContent(null, null, null, listOf(DocumentBlocks.text(text)))
                    BookFormat.HTML -> HtmlDocumentConverter.convert(text)
                    else -> JsonDocumentConverter.convert(text).let { parsed ->
                        // The dedicated viewer validates the original file. Empty objects/arrays,
                        // null and invalid empty files must remain openable for inspection too.
                        if (parsed.blocks.isEmpty()) parsed.copy(blocks = listOf(DocumentBlocks.text(text))) else parsed
                    }
                }
            }
            BookFormat.DOCX -> DocxDocumentConverter.convert(source, extractedDir)
            BookFormat.XLSX -> XlsxDocumentConverter.convert(source)
            BookFormat.PPTX -> PptxDocumentConverter.convert(source)
            else -> throw LocalizedException(text(R.string.error_format_unsupported, source.name))
        }

        if (parsed.blocks.isEmpty()) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        val chapters = Chapterizer.chapterize(parsed.blocks, uiText)
        if (chapters.isEmpty()) {
            throw LocalizedException(text(R.string.error_document_empty, source.name))
        }
        return ConvertedDocument(
            title = parsed.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
            author = parsed.author?.takeIf { it.isNotBlank() },
            language = parsed.language?.takeIf { it.isNotBlank() },
            chapters = chapters,
        )
    }
}
