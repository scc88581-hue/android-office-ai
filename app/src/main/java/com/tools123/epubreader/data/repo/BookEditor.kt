package com.tools123.epubreader.data.repo

import android.content.Context
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.ResourceUiText
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.DocxDocumentConverter
import com.tools123.epubreader.data.document.EditorText
import com.tools123.epubreader.data.document.OfficeWriters
import com.tools123.epubreader.data.document.PptxDocumentConverter
import com.tools123.epubreader.data.document.XlsxDocumentConverter
import com.tools123.epubreader.data.epub.EpubWriter
import com.tools123.epubreader.data.pdf.PdfPlainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class BookEditor(
    context: Context,
    private val books: BookRepository,
    private val importer: BookImporter,
) {
    private val appContext = context.applicationContext
    private val uiText = ResourceUiText(appContext)

    suspend fun load(book: BookEntity): String = withContext(Dispatchers.IO) {
        val format = book.documentFormat
            ?: throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        val source = File(book.filePath)
        when (format) {
            BookFormat.TXT, BookFormat.MARKDOWN -> {
                require(source.length() <= 8L * 1024 * 1024) { "文本编辑支持 8 MB 以内的文件，较大文件请使用阅读模式" }
                com.tools123.epubreader.data.document.SourceTextCodec.decode(source.readBytes())
            }
            BookFormat.EPUB -> EditorText.fromChapters(
                books.chapters(book.id).map { it.title to it.plainText },
            )
            BookFormat.DOCX -> OfficeWriters.plainFromBlocks(
                DocxDocumentConverter.convert(source, File(books.workDirectory(book.id), "edit-media")).blocks,
            )
            BookFormat.XLSX -> XlsxDocumentConverter.readRows(source).joinToString("\n") { row ->
                row.joinToString("\t")
            }
            BookFormat.PPTX -> PptxDocumentConverter.readSlides(source).joinToString("\n---\n")
            BookFormat.PDF -> {
                val words = PdfPlainText.extract(appContext, source)
                if (words.isBlank()) throw LocalizedException(text(R.string.shelf_error_no_pdf_text))
                words
            }
            else -> throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        }
    }

    suspend fun save(book: BookEntity, draft: String): BookEntity = withContext(Dispatchers.IO) {
        val format = book.documentFormat ?: throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        val staged = File.createTempFile("edited-", "." + format.storageExtension, appContext.cacheDir)
        try {
            when (format) {
                BookFormat.MARKDOWN, BookFormat.TXT -> staged.writeText(draft)
                BookFormat.EPUB -> {
                    val chapters = EditorText.toChapters(draft).map { (title, body) ->
                        EpubWriter.Chapter(title, body.lines().map { EpubWriter.Paragraph(it) })
                    }
                    require(chapters.isNotEmpty())
                    staged.writeBytes(EpubWriter.write(EpubWriter.Book(book.id, book.title, book.author, book.language, chapters = chapters)))
                }
                else -> throw LocalizedException(text(R.string.error_format_unsupported, book.title))
            }
            importer.importFromFile(staged, book.title + "." + format.storageExtension).book
        } finally { staged.delete() }
    }
}
