package com.tools123.epubreader.ui.tools

import com.tools123.epubreader.data.pdf.PdfProgress
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.library.DeviceFile
import com.tools123.epubreader.data.library.DeviceFiles
import com.tools123.epubreader.data.library.MediaIndex
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.data.pdf.PdfStamp
import com.tools123.epubreader.data.repo.Conversion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ToolJob {
    MERGE,
    OFFICE,
    PDF_WORD,
    PDF_EPUB,
    PDF_IMAGES,
    CROP_MARGINS,
    PDF_CHINESE_OCR,
    PDF_LONG,
    ENCRYPT,
    DECRYPT,
    WATERMARK,
    SIGN,
}

sealed interface ToolScreen {
    data class Files(val job: ToolJob) : ToolScreen
    data object Album : ToolScreen
    data class Sign(val source: DeviceFile) : ToolScreen
    data class Arrange(
        val pages: List<ImagePdfPage>,
        val suggestedName: String,
    ) : ToolScreen
}

data class DocumentToolsUiState(
    val busy: Boolean = false,
    val cropProgress: Float? = null,
    val ocrPreview: com.tools123.epubreader.data.pdf.PdfOcrPreview? = null,
    val ocrPages: PdfProgress? = null,
    val message: String? = null,
    val error: String? = null,
    val retryName: String? = null,
    val outgoingName: String? = null,
    val outgoingMime: String? = null,
    val screen: ToolScreen? = null,
    val deviceFiles: List<DeviceFile> = emptyList(),
    val filesLoading: Boolean = false,
    val needsAllFiles: Boolean = false,
    val secretJob: ToolJob? = null,
    val secretFiles: List<DeviceFile> = emptyList(),
)

class DocumentToolsViewModel(private val container: AppContainer) : ViewModel() {

    private val uiText = container.uiText
    private val _state = MutableStateFlow(DocumentToolsUiState())
    val state: StateFlow<DocumentToolsUiState> = _state.asStateFlow()
    private var savedInLibrary = false
    private var pending: File? = null
    private var fileLoad = 0

    fun openFiles(job: ToolJob) {
        _state.update { it.copy(screen = ToolScreen.Files(job), deviceFiles = emptyList(), filesLoading = true) }
    }

    fun openAlbum() {
        _state.update { it.copy(screen = ToolScreen.Album) }
    }

    fun openSign(file: DeviceFile) {
        _state.update { it.copy(screen = ToolScreen.Sign(file)) }
    }

    /**
     * Stamps the signatures onto a copy of the picked PDF and hands the result to the save dialog. The sign
     * page stays open underneath, so a failure does not throw the reader's drawing away.
     */
    fun sign(context: Context, item: DeviceFile, marks: List<PdfStamp.Mark>) {
        if (marks.isEmpty() || _state.value.busy) return
        val app = context.applicationContext
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            val temps = mutableListOf<File>()
            try {
                val book = withContext(Dispatchers.IO) { localBook(app, item, temps) }
                deliver(container.conversions.sign(book, marks))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("DocumentTools", "Signature failed", e)
                _state.update { it.copy(busy = false, error = uiText.get(R.string.shelf_error_convert, uiText.reason(e))) }
            } finally {
                temps.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun back() {
        _state.update { it.copy(screen = null, secretJob = null, secretFiles = emptyList()) }
    }

    fun loadFiles(context: Context, job: ToolJob) {
        val generation = ++fileLoad
        val app = context.applicationContext
        _state.update { it.copy(filesLoading = true) }
        viewModelScope.launch {
            val formats = if (job == ToolJob.OFFICE) {
                setOf(BookFormat.DOCX, BookFormat.XLSX, BookFormat.PPTX)
            } else {
                setOf(BookFormat.PDF)
            }
            val files = withContext(Dispatchers.IO) { DeviceFiles.list(app, formats) }
            if (generation != fileLoad) return@launch
            val manager = android.os.Environment.isExternalStorageManager()
            _state.update {
                it.copy(deviceFiles = files, filesLoading = false, needsAllFiles = !manager)
            }
        }
    }

    fun askSecret(files: List<DeviceFile>, job: ToolJob) {
        if (files.isEmpty()) return
        _state.update { it.copy(secretJob = job, secretFiles = files) }
    }

    fun dismissSecret() {
        _state.update { it.copy(secretJob = null, secretFiles = emptyList()) }
    }

    private var documentJob: kotlinx.coroutines.Job? = null
    fun cancelOcr() {
        if (_state.value.ocrPages != null) documentJob?.cancel()
    }

    fun runFiles(context: Context, files: List<DeviceFile>, job: ToolJob, secret: String = "", dpi: Int = 144) {
        if (files.isEmpty() || _state.value.busy) return
        val app = context.applicationContext
        documentJob = viewModelScope.launch {
            _state.update { it.copy(busy = true, ocrPages = PdfProgress().takeIf { job in listOf(ToolJob.PDF_CHINESE_OCR, ToolJob.PDF_EPUB) }, error = null, screen = null, secretJob = null, secretFiles = emptyList()) }
            val temps = mutableListOf<File>()
            try {
                val books = withContext(Dispatchers.IO) { files.map { localBook(app, it, temps) } }
                val result = when (job) {
                    ToolJob.MERGE -> container.conversions.merge(books)
                    ToolJob.OFFICE -> container.conversions.officeToPdf(books.first())
                    ToolJob.PDF_WORD -> container.conversions.convert(books.first(), Conversion.PDF_TO_WORD)
                    ToolJob.PDF_IMAGES -> container.conversions.convert(books.first(), Conversion.PDF_TO_IMAGES, dpi)
                    ToolJob.PDF_EPUB -> {
                        val copy = container.conversions.pdfToEpub(books.first()) { page -> _state.update { it.copy(ocrPages = page) } }
                        com.tools123.epubreader.data.repo.ConvertedFile(File(copy.filePath), "application/epub+zip", copy.title + ".epub", true)
                    }
                    ToolJob.PDF_CHINESE_OCR -> {
                        val copy = container.conversions.chineseOcr(books.first(), { preview -> _state.update { it.copy(ocrPreview = preview) } }) { page ->
                            _state.update { it.copy(ocrPages = page) }
                        }
                        com.tools123.epubreader.data.repo.ConvertedFile(File(copy.filePath), "application/pdf", copy.title + ".pdf", true)
                    }
                    ToolJob.CROP_MARGINS -> container.conversions.cropMargins(books.first()) { done, total ->
                        _state.update { it.copy(cropProgress = done.toFloat() / total) }
                    }
                    ToolJob.PDF_LONG -> container.conversions.convert(books.first(), Conversion.PDF_TO_LONG_IMAGE)
                    ToolJob.ENCRYPT -> container.conversions.encrypt(books.first(), secret)
                    ToolJob.DECRYPT -> container.conversions.decrypt(books.first(), secret)
                    ToolJob.WATERMARK -> container.conversions.watermark(books.first(), secret)
                    // Signing is collected on its own page, which calls sign() with the marks.
                    ToolJob.SIGN -> throw LocalizedException(text(R.string.tools_sign_empty))
                }
                deliver(result)
            } catch (e: CancellationException) {
                _state.update { it.copy(busy = false, cropProgress = null, ocrPages = null, ocrPreview = null) }
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(cropProgress = null, ocrPages = null, ocrPreview = null) }
                android.util.Log.e("DocumentTools", "Tool $job failed", e)
                _state.update { it.copy(busy = false, error = uiText.get(R.string.shelf_error_convert, uiText.reason(e))) }
            } finally {
                temps.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun openArrange(pages: List<ImagePdfPage>, suggestedName: String) {
        if (pages.isEmpty() || _state.value.busy) return
        _state.update { it.copy(screen = ToolScreen.Arrange(pages, suggestedName)) }
    }

    fun composeImages(pages: List<ImagePdfPage>, name: String, directory: Uri) {
        if (pages.isEmpty() || _state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, screen = null) }
            try {
                container.conversions.imagesToPdfAt(pages, name, directory)
                _state.update { it.copy(busy = false, message = uiText.get(R.string.tools_image_pdf_saved)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("DocumentTools", "Image PDF failed", e)
                _state.update { it.copy(busy = false, error = uiText.get(R.string.shelf_error_convert, uiText.reason(e))) }
            }
        }
    }

    fun finishOutgoing(uri: Uri?) {
        val file = pending
        val name = _state.value.outgoingName
        _state.update { it.copy(outgoingName = null, retryName = name.takeIf { uri == null },
            message = if (uri == null && file != null) uiText.get(if (savedInLibrary) R.string.shelf_converted else R.string.conversion_choose_location) else it.message) }
        if (uri == null || file == null) return
        viewModelScope.launch {
            try {
                container.conversions.writeCopy(uri, file)
                if (pending === file) { pending = null; _state.update { it.copy(retryName = null) } }
                _state.update { it.copy(message = uiText.get(R.string.shelf_saved_copy)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (pending === file) _state.update { it.copy(retryName = name) }
                android.util.Log.e("DocumentTools", "Save failed", e)
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_convert, uiText.reason(e))) }
            }
        }
    }

    fun retrySave() { _state.update { it.copy(outgoingName = it.retryName, retryName = null) } }

    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun consumeError() = _state.update { it.copy(error = null) }

    private fun localBook(context: Context, item: DeviceFile, temps: MutableList<File>): BookEntity {
        val file = readable(item) ?: copyIn(context, item, temps)
        return BookEntity(
            id = item.key,
            title = MediaIndex.documentTitle(item.name),
            author = null,
            language = null,
            coverPath = null,
            filePath = file.absolutePath,
            chapterCount = 0,
            addedAt = 0L,
            lastOpenedAt = 0L,
            format = item.format.name,
        )
    }

    private fun readable(item: DeviceFile): File? =
        item.path?.let { File(it) }?.takeIf { it.isFile && it.canRead() && it.length() > 0L }

    private fun copyIn(context: Context, item: DeviceFile, temps: MutableList<File>): File {
        val uri = Uri.parse(item.uri)
        val dir = File(context.cacheDir, "device-pick").apply { mkdirs() }
        val safe = item.name.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80).ifBlank { "file" }
        val dest = File(dir, "${System.nanoTime()}-$safe")
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: throw LocalizedException(text(R.string.error_pick_unreadable))
        if (dest.length() == 0L) {
            dest.delete()
            throw LocalizedException(text(R.string.error_pick_unreadable))
        }
        temps += dest
        return dest
    }

    private suspend fun deliver(result: com.tools123.epubreader.data.repo.ConvertedFile) {
        pending = result.file
        savedInLibrary = result.onShelf
        _state.update {
            it.copy(
                busy = false,
                cropProgress = null,
                ocrPages = null,
                ocrPreview = null,
                retryName = result.displayName.takeIf { result.onShelf },
                message = if (result.onShelf) uiText.get(R.string.shelf_converted) else null,
                outgoingName = result.displayName.takeUnless { result.onShelf },
                outgoingMime = result.mime,
            )
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DocumentToolsViewModel(container) as T
            }
    }
}
