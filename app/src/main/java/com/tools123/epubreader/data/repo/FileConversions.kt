package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.pdf.PdfProgress
import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.pdf.ImagePdfOrder
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.data.pdf.PdfToolException
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.pdf.PdfPages
import com.tools123.epubreader.data.pdf.PdfStamp
import com.tools123.epubreader.data.pdf.CraftDocumentTools
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.CraftTools
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class Conversion {
    WORD_TO_PDF,
    PDF_TO_WORD,
    PDF_TO_IMAGES,
    PDF_TO_LONG_IMAGE,
}

data class ConvertedFile(
    val file: File,
    val mime: String,
    val displayName: String,
    val onShelf: Boolean,
)

internal enum class OcrCopyStatus { NEVER_SAVED, AVAILABLE, IN_TRASH, MISSING }
internal data class OcrCopy(val status: OcrCopyStatus, val book: BookEntity? = null)

class FileConversions(
    context: Context,
    private val importer: BookImporter,
    private val books: com.tools123.epubreader.data.db.BookDao,
) {
    private val appContext = context.applicationContext
    private val outDir = File(appContext.cacheDir, "converted").apply { mkdirs() }


    suspend fun convert(book: BookEntity, kind: Conversion, imageDpi: Int = 144): ConvertedFile = withContext(Dispatchers.IO) {
        val source = File(book.filePath)
        val base = safeName(book.title)
        when (kind) {
            Conversion.WORD_TO_PDF -> officePdf(source, BookFormat.DOCX, base)
            Conversion.PDF_TO_WORD -> {
                val file = File(outDir, "$base.docx")
                CraftDocumentTools.pdf(appContext, listOf(source), file, "docx")
                importer.importFromFile(file, "$base.docx")
                ConvertedFile(file, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "$base.docx", true)
            }
            Conversion.PDF_TO_IMAGES -> {
                val file = File(outDir, "$base-pages.zip")
                CraftDocumentTools.pageImages(appContext, source, file, long = false, dpi = imageDpi)
                ConvertedFile(file, "application/zip", "$base-pages.zip", onShelf = false)
            }
            Conversion.PDF_TO_LONG_IMAGE -> {
                val file = File(outDir, "$base-long.jpg")
                CraftDocumentTools.pageImages(appContext, source, file, long = true)
                ConvertedFile(file, "image/jpeg", "$base-long.jpg", onShelf = false)
            }
        }
    }

    suspend fun imagesToPdf(uris: List<Uri>, name: String): ConvertedFile = withContext(Dispatchers.IO) {
        val safe = safeName(name.ifBlank { "images" })
        val file = File(outDir, "$safe.pdf")
        try {
            CraftDocumentTools.images(appContext, uris.map { ImagePdfPage.Content(it) }, file)
        } catch (e: IllegalArgumentException) {
            throw LocalizedException(text(R.string.error_image_decode), e)
        }
        importer.importFromFile(file, "$safe.pdf")
        ConvertedFile(file, "application/pdf", "$safe.pdf", onShelf = true)
    }

    suspend fun imagesToPdfAt(
        pages: List<ImagePdfPage>,
        name: String,
        directory: Uri,
    ): ConvertedFile = withContext(Dispatchers.IO) {
        val base = ImagePdfOrder.baseName(name)
            ?: throw LocalizedException(text(R.string.tools_image_pdf_name_invalid))
        val safe = safeName(base)
        val file = File(outDir, "$safe.pdf")
        try {
            CraftDocumentTools.images(appContext, pages, file)
        } catch (e: IllegalArgumentException) {
            throw LocalizedException(text(R.string.error_image_decode), e)
        }
        val destination = outputInTree(directory, safe)
        writeCopy(destination, file)
        importer.importFromUri(destination, "$safe.pdf")
        ConvertedFile(file, "application/pdf", "$safe.pdf", onShelf = true)
    }

    suspend fun encrypt(book: BookEntity, password: String): ConvertedFile = withContext(Dispatchers.IO) {
        if (password.isEmpty()) throw LocalizedException(text(R.string.tools_pdf_password_empty))
        val base = safeName(book.title)
        val file = File(outDir, "$base-locked.pdf")
        try {
            CraftDocumentTools.pdf(appContext, listOf(File(book.filePath)), file, "encrypt", JSONObject().put("password", password))
        } catch (e: PdfToolException) {
            throw pdfFailure(e)
        }
        // A locked copy cannot go through the ordinary password-free shelf importer.
        ConvertedFile(file, "application/pdf", "$base-locked.pdf", onShelf = false)
    }

    suspend fun decrypt(book: BookEntity, password: String): ConvertedFile = withContext(Dispatchers.IO) {
        if (password.isEmpty()) throw LocalizedException(text(R.string.tools_pdf_password_empty))
        val base = safeName(book.title)
        val file = File(outDir, "$base-open.pdf")
        try {
            CraftDocumentTools.pdf(appContext, listOf(File(book.filePath)), file, "decrypt", JSONObject().put("password", password))
        } catch (e: PdfToolException) {
            throw pdfFailure(e)
        }
        importer.importFromFile(file, "$base-open.pdf")
        ConvertedFile(file, "application/pdf", "$base-open.pdf", onShelf = true)
    }

    suspend fun pdfToEpub(book: BookEntity, originalTitle: String = book.title, origin: BookEntity = book,
                          progress: (PdfProgress) -> Unit = {}): BookEntity = withContext(Dispatchers.IO) {
        exportLock(origin).withLock {
            val originKey = epubKey(origin)
            val inputKey = epubKey(book)
            (savedOcr(originKey) ?: savedOcr(inputKey))?.let { return@withLock it }
            val file = File.createTempFile("reflow-", ".epub", outDir)
            try {
                com.tools123.epubreader.data.pdf.PdfToEpub.write(appContext, File(book.filePath), file, originalTitle, progress)
                progress(PdfProgress(R.string.pdf_stage_import))
                val output = importer.importFromFile(file, safeName(originalTitle) + ".epub") { copied, _ ->
                    progress(PdfProgress(R.string.pdf_stage_import, bytes = copied))
                }.book
                if (originKey == epubKey(origin) && inputKey == epubKey(book)) {
                    savedResults.edit().putString(originKey, output.id).putString(inputKey, output.id).apply()
                }
                output
            } finally { file.delete() }
        }
    }

    private fun exportLock(book: BookEntity) = exportLocks[(book.id.hashCode() and Int.MAX_VALUE) % exportLocks.size]
    private fun epubKey(book: BookEntity) = "epub:" + sourceOcrKey(book)
    internal suspend fun savedEpub(book: BookEntity) = withContext(Dispatchers.IO) { savedOcr(epubKey(book)) }

    suspend fun chineseOcr(book: BookEntity, onPreview: (com.tools123.epubreader.data.pdf.PdfOcrPreview) -> Unit, progress: (PdfProgress) -> Unit): BookEntity = withContext(Dispatchers.IO) {
        exportLock(book).withLock {
            ocrForReading(book)?.let { return@withLock it }
            val sourceKey = sourceOcrKey(book)
            val file = File.createTempFile("pdf-ocr-", ".pdf", outDir)
            try {
                com.tools123.epubreader.data.pdf.ChinesePdfOcr.write(appContext, File(book.filePath), file, onPreview, progress) { output ->
                    progress(PdfProgress(R.string.pdf_stage_import))
                    importer.importFromFile(output, safeName(book.title) + "-ocr.pdf") { copied, _ ->
                        progress(PdfProgress(R.string.pdf_stage_import, bytes = copied))
                    }.book.also { result ->
                        if (sourceKey == sourceOcrKey(book)) {
                            savedResults.edit().putString(sourceKey, result.id)
                                .putBoolean("result:${result.id}", true).apply()
                        }
                    }
                }
            } finally {
                file.delete()
            }
        }
    }

    private val exportLocks = Array(16) { kotlinx.coroutines.sync.Mutex() }
    private val savedResults = appContext.getSharedPreferences("pdf-ocr-outputs", Context.MODE_PRIVATE)
    private val trash = com.tools123.epubreader.data.library.TrashStore.get(appContext)
    internal suspend fun ocrCopy(id: String): OcrCopy = withContext(Dispatchers.IO) {
        val bookId = savedResults.getString(id, null) ?: return@withContext OcrCopy(OcrCopyStatus.NEVER_SAVED)
        val book = books.byId(bookId) ?: return@withContext OcrCopy(OcrCopyStatus.MISSING)
        when {
            trash.contains("book", bookId) || bookId in com.tools123.epubreader.data.library.DocumentTrash.get(appContext).hiddenBooks() ->
                OcrCopy(OcrCopyStatus.IN_TRASH, book)
            File(book.filePath).isFile -> OcrCopy(OcrCopyStatus.AVAILABLE, book)
            else -> OcrCopy(OcrCopyStatus.MISSING)
        }
    }

    internal suspend fun savedOcr(id: String): BookEntity? = ocrCopy(id).takeIf { it.status == OcrCopyStatus.AVAILABLE }?.book

    private fun sourceOcrKey(book: BookEntity): String {
        val file = File(book.filePath)
        return "source:${book.id}:${file.length()}:${file.lastModified()}"
    }

    internal suspend fun ocrForReading(book: BookEntity): BookEntity? = withContext(Dispatchers.IO) {
        if (savedResults.getBoolean("result:${book.id}", false)) return@withContext book
        savedOcr(sourceOcrKey(book))?.let { return@withContext it }
        com.tools123.epubreader.data.pdf.RemotePdfTasks.find(appContext, File(book.filePath))?.let { task ->
            savedOcr(task.id)?.let { return@withContext it }
        }
        // Earlier local exports had no source association. Recognize one when it is itself open.
        val file = File(book.filePath)
        val published = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "NibFox/PDF")
        book.takeIf { file.parentFile?.canonicalFile == published.canonicalFile &&
            Regex("""(?i).+-ocr(?: \(\d+\))?\.pdf""").matches(file.name) && file.isFile }
    }

    /** Legacy local exports predate source links. A matching name is offered for explicit confirmation. */
    internal suspend fun legacyReadingCopy(source: BookEntity, epub: Boolean): BookEntity? = withContext(Dispatchers.IO) {
        val folder = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "NibFox")
        val recorded = savedResults.all.values.filterIsInstance<String>().toHashSet()
        val names = buildList {
            if (epub) add("EPUB/" + safeName(source.title) + ".epub")
            add("PDF/" + safeName(source.title) + "-ocr.pdf")
        }
        val sourceTime = File(source.filePath).lastModified()
        for (name in names) {
            val file = File(folder, name)
            if (!file.isFile || file.lastModified() < sourceTime) continue
            val result = books.byPath(file.canonicalPath) ?: continue
            if (result.id != source.id && result.id !in recorded && !trash.contains("book", result.id) &&
                result.id !in com.tools123.epubreader.data.library.DocumentTrash.get(appContext).hiddenBooks()) return@withContext result
        }
        null
    }

    internal suspend fun confirmLegacyCopy(source: BookEntity, copy: BookEntity): Boolean = withContext(Dispatchers.IO) {
        if (!File(copy.filePath).isFile || trash.contains("book", copy.id) ||
            copy.id in com.tools123.epubreader.data.library.DocumentTrash.get(appContext).hiddenBooks()) return@withContext false
        savedResults.edit().putString(if (copy.documentFormat == BookFormat.EPUB) epubKey(source) else sourceOcrKey(source), copy.id).apply()
        true
    }

    internal fun linkOcrCopy(taskId: String, bookId: String) {
        savedResults.edit().putString(taskId, bookId).apply()
    }

    suspend fun cropMargins(book: BookEntity, progress: (Int, Int) -> Unit): ConvertedFile = withContext(Dispatchers.IO) {
        val name = safeName(book.title) + "-cropped.pdf"
        val file = File.createTempFile("crop-", ".pdf", outDir)
        try {
            com.tools123.epubreader.data.pdf.PdfMarginCrop.write(appContext, File(book.filePath), file, progress)
            importer.importFromFile(file, name)
            ConvertedFile(file, "application/pdf", name, onShelf = true)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    suspend fun watermark(book: BookEntity, text: String): ConvertedFile = withContext(Dispatchers.IO) {
        val base = safeName(book.title)
        val file = File(outDir, "$base-marked.pdf")
        try {
            CraftDocumentTools.watermark(appContext, File(book.filePath), file, text)
        } catch (e: PdfToolException) {
            throw pdfFailure(e)
        }
        importer.importFromFile(file, "$base-marked.pdf")
        ConvertedFile(file, "application/pdf", "$base-marked.pdf", onShelf = true)
    }

    /**
     * Stamps the signatures the reader drew onto a copy of the PDF. The source file is left alone, so a
     * signed copy is always a new document the reader then saves where they want it.
     */
    suspend fun sign(book: BookEntity, marks: List<PdfStamp.Mark>): ConvertedFile = withContext(Dispatchers.IO) {
        val base = safeName(book.title)
        val file = File(outDir, "$base-signed.pdf")
        try {
            CraftDocumentTools.sign(appContext, File(book.filePath), file, marks)
        } catch (e: PdfToolException) {
            throw pdfFailure(e)
        }
        importer.importFromFile(file, "$base-signed.pdf")
        ConvertedFile(file, "application/pdf", "$base-signed.pdf", onShelf = true)
    }

    suspend fun merge(books: List<BookEntity>): ConvertedFile = withContext(Dispatchers.IO) {
        val files = books.map { File(it.filePath) }.filter { it.isFile }
        if (files.size < 2) throw LocalizedException(text(R.string.tools_need_two_pdfs))
        val file = File(outDir, "merged.pdf")
        CraftDocumentTools.pdf(appContext, files, file, "merge")
        importer.importFromFile(file, "merged.pdf")
        ConvertedFile(file, "application/pdf", "merged.pdf", onShelf = true)
    }

    suspend fun extract(book: BookEntity, spec: String): ConvertedFile = withContext(Dispatchers.IO) {
        val source = File(book.filePath)
        val count = CraftDocumentTools.count(appContext, source)
        val pages = PdfPages.parse(spec, count)
        if (pages.isEmpty()) throw LocalizedException(text(R.string.tools_error_pages))
        val base = safeName(book.title)
        val file = File(outDir, "$base-pages.pdf")
        CraftDocumentTools.pdf(appContext, listOf(source), file, "extract", JSONObject().put("pages", JSONArray(pages.map { it - 1 })))
        importer.importFromFile(file, "$base-pages.pdf")
        ConvertedFile(file, "application/pdf", "$base-pages.pdf", onShelf = true)
    }

    suspend fun rotate(book: BookEntity): ConvertedFile = withContext(Dispatchers.IO) {
        val source = File(book.filePath)
        val base = safeName(book.title)
        val file = File(outDir, "$base-turned.pdf")
        CraftDocumentTools.pdf(appContext, listOf(source), file, "rotate")
        importer.importFromFile(file, "$base-turned.pdf")
        ConvertedFile(file, "application/pdf", "$base-turned.pdf", onShelf = true)
    }

    suspend fun officeToPdf(book: BookEntity): ConvertedFile = withContext(Dispatchers.IO) {
        val format = book.documentFormat
            ?: throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        officePdf(File(book.filePath), format, safeName(book.title))
    }

    private suspend fun officePdf(source: File, format: BookFormat, base: String): ConvertedFile {
        val engine = CraftEngine.forFormat(format)?.takeUnless { it == CraftEngine.PDF }
            ?: throw LocalizedException(text(R.string.error_format_unsupported, source.name))
        val file = File(outDir, "$base.pdf")
        CraftTools.officePdf(appContext, source, engine, file)
        importer.importFromFile(file, "$base.pdf")
        return ConvertedFile(file, "application/pdf", "$base.pdf", onShelf = true)
    }

    suspend fun imagesFromFiles(files: List<File>, name: String): ConvertedFile = withContext(Dispatchers.IO) {
        val safe = safeName(name.ifBlank { "scan" })
        val file = File(outDir, "$safe.pdf")
        try {
            CraftDocumentTools.images(appContext, files.map { ImagePdfPage.Local(it) }, file)
        } catch (e: IllegalArgumentException) {
            throw LocalizedException(text(R.string.error_image_decode), e)
        }
        importer.importFromFile(file, "$safe.pdf")
        ConvertedFile(file, "application/pdf", "$safe.pdf", onShelf = true)
    }

    suspend fun writeCopy(uri: Uri, file: File): Unit = withContext(Dispatchers.IO) {
        appContext.contentResolver.openOutputStream(uri)?.use { output ->
            file.inputStream().use { input -> input.copyTo(output) }
        } ?: throw LocalizedException(text(R.string.shelf_error_export_unwritable))
        Unit
    }

    private fun outputInTree(directory: Uri, base: String): Uri {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { appContext.contentResolver.takePersistableUriPermission(directory, flags) }
        val tree = DocumentFile.fromTreeUri(appContext, directory)
            ?: throw LocalizedException(text(R.string.shelf_error_export_unwritable))
        val created = tree.createFile("application/pdf", base)
            ?: throw LocalizedException(text(R.string.shelf_error_export_unwritable))
        return created.uri
    }

    private fun pdfFailure(error: PdfToolException): LocalizedException {
        val res = when (error.reason) {
            PdfToolException.Reason.BAD_PASSWORD -> R.string.tools_pdf_bad_password
            PdfToolException.Reason.ALREADY_LOCKED -> R.string.tools_pdf_already_locked
            PdfToolException.Reason.NOT_LOCKED -> R.string.tools_pdf_not_locked
            PdfToolException.Reason.WATERMARK_EMPTY -> R.string.tools_pdf_watermark_empty
            PdfToolException.Reason.SIGN_EMPTY -> R.string.tools_sign_empty
        }
        return LocalizedException(text(res), error)
    }

    private fun safeName(name: String): String =
        name.ifBlank { "file" }.replace(Regex("""[\\/:*?"<>|]"""), "_")
}
