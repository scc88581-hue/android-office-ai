package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.db.documentFormat

import kotlinx.coroutines.ensureActive
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.data.repo.Conversion
import com.tools123.epubreader.data.db.LanguageCount
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.repo.BookTask
import com.tools123.epubreader.data.repo.BookTranslateService
import com.tools123.epubreader.data.repo.ExportKind
import com.tools123.epubreader.data.repo.TranslationExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShelfUiState(
    val books: List<BookEntity> = emptyList(),
    val archive: com.tools123.epubreader.data.document.ZipBrowseRequest? = null,
    val lastClosedBookId: String? = null,
    val recentSources: List<com.tools123.epubreader.data.repo.ReadingSource> = emptyList(),
    val importing: Float? = null,
    val converting: Conversion? = null,
    val copyBytes: Pair<Long, Long>? = null,
    val error: String? = null,
    val message: String? = null,
    val loading: Boolean = true,
    val selectMode: Boolean = false,
    val selected: Set<String> = emptySet(),
    val job: ShelfJob? = null,
    val languagePrompt: LanguagePrompt? = null,
    val renameTarget: BookEntity? = null,
    val exportFileName: String? = null,
    val exportMime: String? = null,
    val retryName: String? = null,
    val outgoingName: String? = null,
    val outgoingMime: String? = null,
    val sort: ShelfSort = ShelfSort.RECENT,
    val bookTasks: Map<String, BookTask> = emptyMap(),
    val translationLanguages: Set<String> = emptySet(),
    val exportReady: Map<String, Boolean> = emptyMap(),
    val toast: String? = null,
    val translationModel: String? = null,
    val backgroundBookId: String? = null,
    val limitedScan: Boolean = false,
    val scanning: Boolean = false,
    /** AI versions grouped by the source document they were rebuilt from, newest first. */
    val aiVersions: Map<String, List<BookEntity>> = emptyMap(),
)

enum class ShelfJobKind { TRANSLATE, EXPORT }

data class ShelfJob(
    val kind: ShelfJobKind,
    val bookTitle: String,
    val done: Int = 0,
    val total: Int = 0,
    val indeterminate: Boolean = false,
)

enum class LanguagePurpose { TRANSLATE, EXPORT }

data class LanguagePrompt(
    val bookId: String,
    val bookTitle: String,
    val purpose: LanguagePurpose,
    val current: String,
    val saved: List<LanguageCount>,
    val exportKind: ExportKind = ExportKind.TEXT,
)

object ShelfMapping {
    fun toState(books: List<BookEntity>, importing: Float?, error: String?): ShelfUiState =
        ShelfUiState(books = books, importing = importing, error = error, aiVersions = aiVersionsOf(books))

    fun aiVersionsOf(books: List<BookEntity>): Map<String, List<BookEntity>> =
        books.filter { it.originId != null }.groupBy { it.originId!! }

    fun progressFraction(done: Int, total: Int): Float =
        if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    fun batchFraction(index: Int, count: Int, fileFraction: Float): Float {
        if (count <= 0) return 0f
        val finished = index.coerceIn(0, count)
        val part = fileFraction.coerceIn(0f, 1f)
        return ((finished + part) / count).coerceIn(0f, 1f)
    }

    fun toggleSelection(selected: Set<String>, id: String): Set<String> =
        if (id in selected) selected - id else selected + id

    fun deletable(state: ShelfUiState): List<String> =
        if (state.selectMode) state.selected.toList() else emptyList()
}

class ShelfViewModel(private val container: AppContainer) : ViewModel() {

    private val uiText = container.uiText

    private val sortPrefs = com.tools123.epubreader.Tools123ReaderApp.instance.getSharedPreferences("shelf-sort", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(ShelfUiState(lastClosedBookId = container.books.legacyClosedBookId, sort = runCatching {
        ShelfSort.valueOf(sortPrefs.getString("order", ShelfSort.RECENT.name)!!)
    }.getOrDefault(ShelfSort.RECENT)))
    val state: StateFlow<ShelfUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var scanJob: Job? = null
    private val reloadGate = Mutex()
    private var pendingExport: TranslationExporter.Prepared? = null
    private var savedInLibrary = false
    private var pendingOutgoing: java.io.File? = null

    init {
        viewModelScope.launch {
            container.books.recentSources.collect { sources -> _state.update { it.copy(recentSources = sources) } }
        }
        refresh()
        // Keep usage metadata live without rescanning storage or rebuilding the library on return.
        viewModelScope.launch {
            container.db.bookDao().observeOpened().collect { stamps ->
                val times = stamps.associate { it.id to it.lastOpenedAt }
                _state.update { current -> current.copy(books = current.books.map { book ->
                    times[book.id]?.let { book.copy(lastOpenedAt = it) } ?: book
                }) }
            }
        }
        viewModelScope.launch {
            combine(container.bookTasks.tasks, container.settings.apiConfig) { tasks, api ->
                tasks to ShelfFiles.translationLanguages(tasks.values, api.targetLanguage)
            }.collect { (tasks, languages) ->
                _state.update { it.copy(bookTasks = tasks, translationLanguages = languages) }
            }
        }
        scanLibrary()
    }

    fun setSort(sort: ShelfSort) {
        sortPrefs.edit().putString("order", sort.name).apply()
        _state.update { it.copy(sort = sort) }
    }

    private val archiveParents = mutableListOf<com.tools123.epubreader.data.document.ZipBrowseRequest>()
    private fun showArchive(request: com.tools123.epubreader.data.document.ZipBrowseRequest) {
        _state.value.archive?.let { archiveParents += it }
        _state.update { it.copy(archive = request) }
    }
    fun closeArchive() {
        val leaving = _state.value.archive
        val parent = archiveParents.removeLastOrNull()?.let {
            it.copy(folder = leaving?.sourcePath?.let { path -> java.io.File(path).parent } ?: it.root,
                token = java.util.UUID.randomUUID().toString())
        }
        if (parent != null) container.zipArchives.activate(parent.root) else container.zipArchives.close()
        _state.update { it.copy(archive = parent) }
    }

    private fun reportCopy(bytes: Long, total: Long) {
        _state.update { it.copy(copyBytes = bytes to total) }
    }

    private suspend fun sameSource(context: Context, uri: Uri, path: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val original = java.io.File(path)
            if (!original.isFile) return@withContext false
            if (com.tools123.epubreader.data.repo.LibrarySources.local(context, uri) == original) return@withContext true
            val left = ByteArray(64 * 1024)
            val right = ByteArray(left.size)
            context.contentResolver.openInputStream(uri)?.buffered()?.use { remote ->
                java.io.DataInputStream(original.inputStream().buffered()).use { local ->
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val count = remote.read(left)
                        if (count < 0) return@withContext local.read() == -1
                        try { local.readFully(right, 0, count) }
                        catch (_: java.io.EOFException) { return@withContext false }
                        for (index in 0 until count) if (left[index] != right[index]) return@withContext false
                    }
                }
            }
            false
        }

    fun openPickedFile(uri: Uri, allowDevicePath: Boolean = true, onFailure: ((String) -> Unit)? = null, onArchive: (() -> Unit)? = null, onOpen: (String) -> Unit) {
        if (_state.value.importing != null || _state.value.job != null) {
            _state.update { it.copy(toast = uiText.get(R.string.shelf_error_busy)) }
            return
        }
        _state.update { it.copy(importing = 0f) }
        viewModelScope.launch {
            try {
                val context = com.tools123.epubreader.Tools123ReaderApp.instance
                val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }.orEmpty()
                }
                if (name.endsWith(".zip", ignoreCase = true)) {
                    val request = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val localPath = if (!allowDevicePath) null else runCatching {
                            context.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use {
                                if (it.moveToFirst()) it.getString(0) else null
                            }
                        }.getOrNull()?.let { java.io.File(it) }
                        if (localPath?.isFile == true) return@withContext container.zipArchives.prepare(localPath, name)
                        val temporary = java.io.File.createTempFile("browse-zip-", ".zip", context.cacheDir)
                        try {
                            context.contentResolver.openInputStream(uri)!!.use { input -> temporary.outputStream().use { input.copyTo(it) } }
                            val hash = java.security.MessageDigest.getInstance("SHA-256")
                            temporary.inputStream().use { input ->
                                val buffer = ByteArray(8192)
                                while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
                            }
                            container.zipArchives.prepare(temporary, name, "$uri|${hash.digest().joinToString("") { "%02x".format(it) }}", sourcePath = null)
                        } finally { temporary.delete() }
                    }
                    showArchive(request)
                    container.books.rememberSource(com.tools123.epubreader.data.repo.ReadingSourceKind.ARCHIVE, request.root, request.archiveName)
                    onArchive?.invoke()
                    return@launch
                }
                val openedUris = context.getSharedPreferences("opened_document_uris", Context.MODE_PRIVATE)
                val previous = openedUris.getString(uri.toString(), null)?.let { id ->
                    container.books.book(id)?.takeUnless { com.tools123.epubreader.data.library.TrashStore.get(context).contains("book", id) }
                }
                if (previous != null && sameSource(context, uri, previous.filePath)) {
                    onOpen(previous.id)
                    return@launch
                }
                val book = container.importer.importFromUri(uri, onCopy = ::reportCopy) { progress ->
                    _state.update { it.copy(importing = progress, copyBytes = it.copyBytes.takeIf { progress < 0.3f }) }
                }.book
                openedUris.edit().putString(uri.toString(), book.id).apply()
                reload()
                onOpen(book.id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.e("Shelf", "Open selected document failed", e)
                val message = uiText.get(R.string.open_document_failure, uiText.reason(e))
                if (onFailure != null) onFailure(message) else _state.update { it.copy(error = message) }
            } finally { _state.update { it.copy(copyBytes = null, importing = null) } }
        }
    }

    /** Publish a new document to shared storage and index the resulting file. */
    fun createDocument(format: com.tools123.epubreader.data.document.BookFormat, onOpen: (String) -> Unit) {
        if (_state.value.importing != null || _state.value.job != null) {
            _state.update { it.copy(toast = uiText.get(R.string.shelf_error_busy)) }
            return
        }
        _state.update { it.copy(importing = 0f) }
        viewModelScope.launch {
            try {
                val context = com.tools123.epubreader.Tools123ReaderApp.instance
                val name = newDocumentName(format)
                val stub = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dir = java.io.File(context.cacheDir, "new-documents").apply { mkdirs() }
                    java.io.File(dir, name).also { com.tools123.epubreader.data.document.NewDocuments.write(it, format) }
                }
                val book = try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        container.importer.importFromFile(stub, name, ::reportCopy).book
                    }
                } finally {
                    stub.delete()
                }
                reload()
                onOpen(book.id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.e("Shelf", "Create document failed", e)
                _state.update { it.copy(error = uiText.get(R.string.ui_create_failed, uiText.reason(e))) }
            } finally { _state.update { it.copy(copyBytes = null, importing = null) } }
        }
    }

    /** "Untitled.pdf", then "Untitled 2.pdf": a second new file must not inherit the first's title. */
    private fun newDocumentName(format: com.tools123.epubreader.data.document.BookFormat): String {
        val base = uiText.get(R.string.ui_untitled)
        val ext = format.storageExtension
        val taken = _state.value.books.mapTo(HashSet()) { java.io.File(it.filePath).name }
        var candidate = "$base.$ext"
        var n = 2
        while (candidate in taken) {
            candidate = "$base $n.$ext"
            n++
        }
        return candidate
    }

    fun openDeviceFile(file: java.io.File, onOpen: (String) -> Unit) {
        if (_state.value.importing != null || _state.value.job != null) {
            _state.update { it.copy(toast = uiText.get(R.string.shelf_error_busy)) }
            return
        }
        val context = com.tools123.epubreader.Tools123ReaderApp.instance
        if (file.extension.equals("zip", true)) {
            _state.update { it.copy(importing = 0f) }
            viewModelScope.launch {
                try {
                    val request = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.prepare(file) }
                    showArchive(request)
                    container.books.rememberSource(com.tools123.epubreader.data.repo.ReadingSourceKind.ARCHIVE, request.root, request.archiveName)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { _state.update { it.copy(error = "解压失败：${uiText.reason(e)}") } }
                finally { _state.update { it.copy(copyBytes = null, importing = null) } }
            }
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.touchFile(file) }
        if (com.tools123.epubreader.data.document.BookFormats.fromFileName(file.name) == null) {
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                rememberFile(file)
            } catch (e: Exception) { _state.update { it.copy(error = "无法打开此文件：没有可用的应用或文件访问权限") } }
            return
        }
        _state.update { it.copy(importing = 0f) }
        viewModelScope.launch {
            try {
                val prefs = context.getSharedPreferences("opened_device_files", Context.MODE_PRIVATE)
                val identity = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    container.zipArchives.fileIdentity(file)
                }
                val existing = prefs.getString(identity, null)?.let { id -> _state.value.books.firstOrNull { it.id == id } }
                if (existing != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.touchFile(file, existing.id) }
                    onOpen(existing.id); return@launch
                }
                val book = container.importer.importFromFile(file, file.name, ::reportCopy).book
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.touchFile(file, book.id) }
                prefs.edit().putString(identity, book.id).apply()
                reload()
                onOpen(book.id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.update { it.copy(error = "打开文件失败：${uiText.reason(e)}") } }
            finally { _state.update { it.copy(copyBytes = null, importing = null) } }
        }
    }

    fun reopenArchive(source: com.tools123.epubreader.data.repo.ReadingSource) {
        if (!java.io.File(source.target).isDirectory) {
            _state.update { it.copy(error = uiText.get(R.string.archive_expired)) }
            return
        }
        container.zipArchives.activate(source.target)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.touchFile(java.io.File(source.target)) }
        showArchive(com.tools123.epubreader.data.document.ZipBrowseRequest(source.target, source.title, null))
        container.books.rememberSource(source.kind, source.target, source.title)
    }

    fun rememberFile(file: java.io.File) {
        if (com.tools123.epubreader.data.document.BookFormats.fromFileName(file.name) == null) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { container.zipArchives.touchFile(file) }
        container.books.rememberSource(com.tools123.epubreader.data.repo.ReadingSourceKind.FILE, file.absolutePath, file.name)
    }

    fun rescanAfterFileAccess() {
        val previous = scanJob
        viewModelScope.launch {
            previous?.join()
            scanLibrary()
        }
    }

    fun stopScan() {
        pendingManualScan = false
        scanJob?.cancel()
    }

    private var pendingManualScan = false
    private var reportScan = false

    fun scanLibrary(userRequested: Boolean = false) {
        if (userRequested) reportScan = true
        if (scanJob?.isActive == true) {
            if (userRequested) pendingManualScan = true
            return
        }
        scanJob = viewModelScope.launch {
            _state.update { it.copy(scanning = true) }
            try {
                var lastRefresh = 0L
                var added = 0
                var failed = 0
                do {
                    pendingManualScan = false
                    val result = container.scanner.importNew {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastRefresh >= 500) {
                            reload()
                            lastRefresh = now
                        }
                    }
                    added += result.added
                    failed = result.failed
                } while (pendingManualScan)
                reload()
                if (reportScan) _state.update { it.copy(
                    toast = uiText.get(R.string.scan_report, added, failed),
                    limitedScan = !android.os.Environment.isExternalStorageManager()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { current ->
                    current.copy(error = uiText.get(R.string.shelf_error_load, uiText.reason(e)))
                }
            } finally {
                reportScan = false
                _state.update { it.copy(scanning = false, loading = false) }
            }
        }
    }

    fun consumeToast() {
        _state.update { it.copy(toast = null) }
    }

    fun refresh() {
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() = reloadGate.withLock {
        try {
            val books = container.books.books()
            _state.update { current ->
                current.copy(books = books, aiVersions = ShelfMapping.aiVersionsOf(books), loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update { current ->
                current.copy(
                    loading = false,
                    error = uiText.get(R.string.shelf_error_load, uiText.reason(e)),
                )
            }
        }
    }

    fun importAll(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing != null) return
        if (_state.value.job != null) {
            _state.update { it.copy(error = uiText.get(R.string.shelf_error_busy)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(importing = 0f, error = null, message = null) }
            val failures = mutableListOf<String>()
            val notes = mutableListOf<String>()
            var imported = 0
            uris.forEachIndexed { index, uri ->
                try {
                    container.importer.importFromUri(uri, onCopy = ::reportCopy) { fraction ->
                        _state.update {
                            it.copy(importing = ShelfMapping.batchFraction(index, uris.size, fraction), copyBytes = it.copyBytes.takeIf { fraction < 0.3f })
                        }
                    }.note?.let { notes += uiText.get(it) }
                    imported += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failures += uiText.reason(e)
                }
            }
            _state.update { it.copy(copyBytes = null, importing = null) }
            refresh()
            val note = notes.joinToString("\n")
            when {
                failures.isEmpty() && uris.size > 1 && note.isNotEmpty() ->
                    _state.update {
                        it.copy(message = uiText.get(R.string.shelf_imported_count, imported) + "\n" + note)
                    }
                failures.isEmpty() && uris.size > 1 ->
                    _state.update { it.copy(message = uiText.get(R.string.shelf_imported_count, imported)) }
                failures.isEmpty() && note.isNotEmpty() ->
                    _state.update { it.copy(message = note) }
                failures.size == uris.size ->
                    _state.update {
                        it.copy(error = uiText.get(R.string.shelf_error_import, failures.first()))
                    }
                failures.isNotEmpty() ->
                    _state.update {
                        it.copy(
                            error = uiText.get(
                                R.string.shelf_error_import_partial,
                                failures.size,
                                failures.first(),
                            ),
                        )
                    }
            }
        }
    }

    fun enterSelectMode(bookId: String? = null) {
        _state.update { it.copy(selectMode = true, selected = if (bookId == null) it.selected else setOf(bookId)) }
    }

    fun exitSelectMode() {
        _state.update { it.copy(selectMode = false, selected = emptySet()) }
    }

    fun toggleSelection(bookId: String) {
        _state.update { it.copy(selected = ShelfMapping.toggleSelection(it.selected, bookId)) }
    }

    fun selectAll(ids: List<String>) {
        _state.update { it.copy(selected = ids.toSet()) }
    }

    fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                ids.forEach { container.bookTasks.cancel(it) }
                container.books.deleteMany(ids.toList())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_delete, uiText.reason(e))) }
            }
            _state.update { it.copy(selectMode = false, selected = emptySet()) }
            refresh()
        }
    }

    fun openRename(book: BookEntity) {
        _state.update { it.copy(renameTarget = book) }
    }

    fun closeRename() {
        _state.update { it.copy(renameTarget = null) }
    }

    fun rename(bookId: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            try {
                container.books.rename(bookId, clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_rename, uiText.reason(e))) }
            }
            _state.update { it.copy(renameTarget = null) }
            refresh()
        }
    }

    fun togglePin(bookId: String) {
        val book = _state.value.books.firstOrNull { it.id == bookId } ?: return
        viewModelScope.launch {
            try {
                container.books.setPinned(bookId, !book.pinned)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_pin, uiText.reason(e))) }
            }
            refresh()
        }
    }

    private fun canTranslateAll(bookId: String): Boolean {
        val book = _state.value.books.firstOrNull { it.id == bookId } ?: return false
        if (book.documentFormat?.supportsFullTranslation == true) return true
        _state.update { it.copy(toast = uiText.get(R.string.shelf_translate_unsupported)) }
        return false
    }

    fun requestTranslate(bookId: String) {
        if (!canTranslateAll(bookId)) return
        val model = try { container.onlineAi.translationModel() } catch (failure: Exception) {
            _state.update { it.copy(toast = uiText.reason(failure)) }
            return
        }
        _state.update { it.copy(backgroundBookId = bookId, translationModel = model) }
    }

    fun confirmBackground() {
        val bookId = _state.value.backgroundBookId ?: return
        _state.update { it.copy(backgroundBookId = null) }
        openLanguagePrompt(bookId, LanguagePurpose.TRANSLATE)
    }

    fun dismissBackground() {
        _state.update { it.copy(backgroundBookId = null) }
    }

    fun prepareExport(bookId: String) {
        viewModelScope.launch {
            val config = try {
                container.settings.apiConfig.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return@launch
            }
            val ready = try {
                container.bookTasks.isComplete(bookId, config)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            _state.update { it.copy(exportReady = it.exportReady + (bookId to ready)) }
        }
    }

    fun blockExport() {
        _state.update { it.copy(toast = uiText.get(R.string.shelf_export_need_full)) }
    }

    fun openLanguagePrompt(bookId: String, purpose: LanguagePurpose, kind: ExportKind = ExportKind.TEXT) {
        if (purpose == LanguagePurpose.TRANSLATE && !canTranslateAll(bookId)) return
        if (_state.value.job != null) {
            _state.update { it.copy(toast = uiText.get(R.string.shelf_error_busy)) }
            return
        }
        if (_state.value.languagePrompt != null) return
        val book = _state.value.books.firstOrNull { it.id == bookId } ?: return
        viewModelScope.launch {
            val config = try {
                container.settings.apiConfig.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ApiConfig()
            }
            val saved = try {
                container.translations.countsByLanguage(bookId, config)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
            _state.update {
                it.copy(
                    languagePrompt = LanguagePrompt(bookId, book.title, purpose, config.targetLanguage, saved, kind),
                )
            }
        }
    }

    fun closeLanguagePrompt() {
        _state.update { it.copy(languagePrompt = null) }
    }

    fun startTranslateAll(context: Context, bookId: String, language: String) {
        if (!canTranslateAll(bookId)) return
        val target = language.trim()
        if (target.isEmpty() || _state.value.bookTasks[bookId]?.running == true) return
        _state.update { it.copy(languagePrompt = null) }
        if (runCatching { container.onlineAi.translationModel() }.getOrElse { requestTranslate(bookId); return } != _state.value.translationModel) {
            requestTranslate(bookId)
            return
        }
        BookTranslateService.start(context.applicationContext, bookId, target)
    }

    fun stopJob() {
        val running = _state.value.bookTasks.values.firstOrNull { it.running } ?: return
        stopTask(running.bookId)
    }

    fun deleteTasks(ids: Set<String>) = container.bookTasks.remove(ids)

    fun resumeTask(context: Context, bookId: String) {
        val task = _state.value.bookTasks[bookId] ?: return
        if (!task.running && !task.complete) startTranslateAll(context, bookId, task.language)
    }

    fun pauseTask(bookId: String) = container.bookTasks.cancel(bookId)

    fun stopTask(bookId: String) {
        val running = _state.value.bookTasks[bookId] ?: return
        if (!running.running) return
        container.bookTasks.cancel(bookId)
        _state.update { it.copy(message = uiText.get(R.string.shelf_translating_stopped, running.done)) }
    }

    fun startExport(bookId: String, language: String, kind: ExportKind = ExportKind.TEXT) {
        val target = language.trim()
        if (target.isEmpty() || _state.value.job != null) return
        val book = _state.value.books.firstOrNull { it.id == bookId }
        _state.update { it.copy(languagePrompt = null) }
        job = viewModelScope.launch {
            val config = container.settings.apiConfig.first().copy(targetLanguage = target).normalized()
            container.settings.updateTargetLanguage(config.targetLanguage)
            _state.update {
                it.copy(job = ShelfJob(ShelfJobKind.EXPORT, book?.title.orEmpty(), indeterminate = true))
            }
            try {
                val prepared = container.exporter.prepare(bookId, config, kind)
                pendingExport = prepared
                _state.update {
                    it.copy(
                        job = null,
                        exportFileName = TranslationExporter.fileNameOf(
                            book?.title.orEmpty(),
                            config.targetLanguage,
                            TranslationExporter.extensionOf(kind),
                        ),
                        exportMime = TranslationExporter.mimeOf(kind),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(job = null, error = uiText.get(R.string.shelf_error_export, uiText.reason(e)))
                }
            }
        }
    }

    fun finishExport(uri: Uri?) {
        val prepared = pendingExport
        pendingExport = null
        _state.update { it.copy(exportFileName = null, exportMime = null) }
        if (uri == null || prepared == null) return
        viewModelScope.launch {
            try {
                container.exporter.write(uri, prepared)
                val message = if (prepared.untranslated > 0) {
                    uiText.get(
                        R.string.shelf_export_done_partial,
                        prepared.translated,
                        prepared.untranslated,
                    )
                } else {
                    uiText.get(R.string.shelf_export_done, prepared.translated)
                }
                _state.update { it.copy(message = message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_export, uiText.reason(e))) }
            }
        }
    }



    fun convert(book: BookEntity, kind: Conversion) {
        if (_state.value.importing != null || _state.value.job != null) return
        _state.update { it.copy(importing = 0f, converting = kind, error = null) }
        viewModelScope.launch {
            try {
                val result = container.conversions.convert(book, kind)
                pendingOutgoing = result.file
                savedInLibrary = result.onShelf
                _state.update {
                    it.copy(
                        importing = null, converting = null,
                        retryName = result.displayName.takeIf { result.onShelf },
                        message = if (result.onShelf) uiText.get(R.string.converted_file_name, result.displayName) else null,
                        outgoingName = result.displayName.takeUnless { result.onShelf },
                        outgoingMime = result.mime,
                    )
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(copyBytes = null, importing = null, converting = null, error = uiText.get(R.string.shelf_error_convert, uiText.reason(e)))
                }
            }
        }
    }

    fun composeImages(pages: List<ImagePdfPage>, name: String, directory: Uri) {
        if (pages.isEmpty() || _state.value.importing != null) return
        viewModelScope.launch {
            _state.update { it.copy(importing = 0f, error = null) }
            try {
                container.conversions.imagesToPdfAt(pages, name, directory)
                _state.update {
                    it.copy(
                        importing = null,
                        message = uiText.get(R.string.tools_image_pdf_saved),
                    )
                }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(copyBytes = null, importing = null, error = uiText.get(R.string.shelf_error_convert, uiText.reason(e)))
                }
            }
        }
    }

    fun retrySave() { _state.update { it.copy(outgoingName = it.retryName, retryName = null) } }

    fun finishOutgoing(uri: Uri?) {
        val file = pendingOutgoing
        val name = _state.value.outgoingName
        _state.update { it.copy(outgoingName = null, retryName = name.takeIf { uri == null },
            message = if (uri == null && file != null) uiText.get(if (savedInLibrary) R.string.shelf_converted else R.string.conversion_choose_location) else it.message) }
        if (uri == null || file == null) return
        viewModelScope.launch {
            try {
                container.conversions.writeCopy(uri, file)
                if (pendingOutgoing === file) { pendingOutgoing = null; _state.update { it.copy(retryName = null) } }
                val savedName = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.tools123.epubreader.Tools123ReaderApp.instance.contentResolver.query(uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    } }.getOrNull()
                } ?: name ?: file.name
                _state.update { it.copy(message = uiText.get(R.string.saved_copy_destination, savedName)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (pendingOutgoing === file) _state.update { it.copy(retryName = name) }
                _state.update { it.copy(error = uiText.get(R.string.shelf_error_convert, uiText.reason(e))) }
            }
        }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ShelfViewModel(container) as T
            }
    }
}
