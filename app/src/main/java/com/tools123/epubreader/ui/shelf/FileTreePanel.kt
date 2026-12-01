package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.ui.i18n.uiText

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.data.library.FileTree
import com.tools123.epubreader.data.library.FileTreeEntry
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

data class FileTreeState(
    val revision: Int = 0,
    val roots: List<FileTreeEntry> = emptyList(),
    val children: Map<String, List<FileTreeEntry>> = emptyMap(),
    val loading: Set<String> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val fileCounts: Map<String, Int?> = emptyMap(),
    val access: Boolean = false,
)

class FileTreeViewModel(private val context: Context) : ViewModel() {
    private val mutable = MutableStateFlow(FileTreeState())
    val state = mutable.asStateFlow()
    private var generation = 0
    private val counting = mutableSetOf<Pair<Int, String>>()
    private val countGate = kotlinx.coroutines.sync.Semaphore(2)
    fun countFiles(path: String) {
        val version = generation
        val key = version to path
        if (path in mutable.value.fileCounts || !counting.add(key)) return
        viewModelScope.launch {
            try {
                countGate.acquire()
                val count = try { withContext(Dispatchers.IO) {
                    runCatching {
                        val started = System.nanoTime()
                        java.nio.file.Files.newDirectoryStream(File(path).toPath()).use { entries ->
                            var files = 0
                            for (entry in entries) {
                                if (System.nanoTime() - started >= 500_000_000L) return@use null
                                val child = entry.toFile()
                                if (!child.isHidden && child.isFile) files++
                            }
                            files
                        }
                    }.getOrNull()
                } } finally { countGate.release() }
                if (version == generation) mutable.update { it.copy(fileCounts = it.fileCounts + (path to count)) }
            } finally { counting.remove(key) }
        }
    }
    fun refresh(folder: String?) {
        val version = ++generation
        viewModelScope.launch {
            val roots = withContext(Dispatchers.IO) {
                context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { volume ->
                    volume.directory?.let { FileTreeEntry(it.absolutePath, volume.getDescription(context), true, 0, 0) }
                }.distinctBy { it.path }
            }
            if (version != generation) return@launch
            // Keep visible rows while refreshing; an empty intermediate list discards
            // LazyColumn's restored viewport when returning from a document.
            mutable.value = mutable.value.copy(revision = version, roots = roots,
                loading = emptySet(), errors = emptyMap(), fileCounts = emptyMap(),
                access = Environment.isExternalStorageManager())
            folder?.let { load(it, version) }
        }
    }
    fun retry(path: String) = load(path, generation)
    private fun load(path: String, version: Int) {
        if (path in mutable.value.loading) return
        mutable.update { it.copy(loading = it.loading + path, errors = it.errors - path) }
        viewModelScope.launch {
            try {
                val files = withContext(Dispatchers.IO) { FileTree.children(File(path)) }
                if (version != generation) return@launch
                mutable.update { it.copy(children = (it.children + (path to files)).entries.toList().takeLast(16).associate { entry -> entry.toPair() }) }

            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (version == generation) mutable.update { it.copy(errors = it.errors + (path to (e.message ?: uiText(com.tools123.epubreader.R.string.ui_could_not_read)))) }
            } finally {
                if (version == generation) mutable.update { it.copy(loading = it.loading - path) }
            }
        }
    }
}

@Composable
fun FileTreePanel(sort: ShelfSort, refreshRevision: Int = 0, filter: ShelfFilter? = null, active: Boolean = true, archive: com.tools123.epubreader.data.document.ZipBrowseRequest? = null, onCloseArchive: () -> Unit = {}, onOpen: (File) -> Unit, onAi: (File) -> Unit, onConvert: (File) -> Unit = {}, onImageOpened: (File) -> Unit = {}) {
    val context = LocalContext.current
    val vm: FileTreeViewModel = viewModel(factory = remember(context) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = FileTreeViewModel(context.applicationContext) as T
    } })
    val state by vm.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("file-tree", Context.MODE_PRIVATE) }
    val rootPath = remember { Environment.getExternalStorageDirectory().absolutePath }
    var folder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(rootPath) }
    val folderFocus = androidx.compose.ui.platform.LocalFocusManager.current
    val currentFolder by rememberUpdatedState(folder)
    DisposableEffect(lifecycle, active, refreshRevision) {
        val observer = LifecycleEventObserver { _, event ->
            if (active && event == Lifecycle.Event.ON_RESUME) vm.refresh(currentFolder)
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var returnFolder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var zipReturnIndex by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var zipReturnOffset by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var restoreZipPosition by remember { mutableStateOf(false) }
    var returnQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var previousArchive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(archive?.token) {
        if (archive != null) {
            if (previousArchive == null) {
                returnFolder = if (query.isNotEmpty()) folder else archive.sourcePath?.let { File(it).parent } ?: folder
                returnQuery = query
            }
            folderFocus.clearFocus()
            folder = archive.folder
            query = ""
            previousArchive = archive.root
            vm.retry(archive.folder)
        } else if (previousArchive != null) {
            folder = returnFolder ?: rootPath
            query = returnQuery
            previousArchive = null
            restoreZipPosition = true
            folder?.let(vm::retry)
        }
    }
    val readOnly = archive != null
    DisposableEffect(archive?.root, active, lifecycle) {
        val store = com.tools123.epubreader.Tools123ReaderApp.instance.container.zipArchives
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && active) archive?.let { store.activate(it.root) }
            if (event == Lifecycle.Event.ON_PAUSE) store.close()
        }
        if (active) archive?.let { store.activate(it.root) }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); store.close() }
    }
    var pins by remember { mutableStateOf(prefs.getStringSet("pins", emptySet())!!.toSet()) }
    var details by remember { mutableStateOf<FileTreeEntry?>(null) }
    var searchMessage by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchStop by remember { mutableStateOf<java.util.concurrent.atomic.AtomicBoolean?>(null) }
    val searchScope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<FileTreeEntry>>(emptyList()) }
    fun openFolder(path: String) {
        folderFocus.clearFocus()
        folder = path; query = ""
    }
    fun goUp() {
        if (archive != null) {
            if (folder == archive.root) onCloseArchive()
            else folder = folder?.let { File(it).parent }?.takeIf { it == archive.root || it.startsWith(archive.root + File.separator) } ?: archive.root
            query = ""
            return
        }
        val parent = folder?.let { File(it).parentFile }
        folder = parent?.path?.takeIf { path -> path == rootPath || path.startsWith(rootPath + File.separator) } ?: rootPath
        query = ""
    }
    androidx.activity.compose.BackHandler(active && (archive != null || folder != rootPath || query.isNotEmpty())) {
        if (query.isNotEmpty()) query = "" else goUp()
    }
    LaunchedEffect(query, folder, refreshRevision) {
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        searchStop = stop
        results = emptyList(); searchMessage = null; searching = false
        if (query.isBlank()) return@LaunchedEffect
        searching = true
        try {
            delay(300)
            val found = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                FileTree.search(listOf(File(folder ?: rootPath)), query,
                    shouldStop = { stop.get() },
                    onProgress = { partial -> searchScope.launch {
                        if (searchStop === stop && !stop.get()) results = partial
                    } },
                    checkCancelled = { job.ensureActive() })
            }
            results = found.entries
            searchMessage = (if (found.limited) "已达搜索上限，已找到 " else if (found.stopped) uiText(com.tools123.epubreader.R.string.ui_stopped_found) else uiText(com.tools123.epubreader.R.string.ui_search_complete_found)) + uiText(com.tools123.epubreader.R.string.file_search_count, found.entries.size) +
                if (found.unreadable > 0) uiText(com.tools123.epubreader.R.string.file_unreadable_folders, found.unreadable) else ""
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            android.util.Log.e("FileTree", "Folder search failed", e)
            searchMessage = uiText(com.tools123.epubreader.R.string.file_search_failed)
        } finally {
            stop.set(true)
            if (searchStop === stop) searching = false
        }
    }
    LaunchedEffect(folder, state.children, state.errors) {
        folder?.takeIf { it !in state.children && it !in state.loading && it !in state.errors }?.let(vm::retry)
    }
    val rows = remember(state.roots, state.children, sort, folder, query, results, filter, readOnly) {
        val order = when (sort) {
            ShelfSort.NAME -> compareBy<FileTreeEntry> { it.name.lowercase() }
            ShelfSort.NAME_DESC -> compareByDescending { it.name.lowercase() }
            ShelfSort.SIZE -> compareByDescending { it.bytes }
            ShelfSort.SIZE_ASC -> compareBy { it.bytes }
            ShelfSort.RECENT, ShelfSort.MODIFIED -> compareByDescending { it.modified }
            ShelfSort.MODIFIED_ASC -> compareBy { it.modified }
        }
        val entries = if (query.isNotBlank()) results else folder?.let { state.children[it].orEmpty() } ?: state.roots
        entries.filter { readOnly || it.directory || matchesDeviceType(it.name, filter) }.sortedWith(compareByDescending<FileTreeEntry> { it.directory }.then(order).thenBy { it.name }).map { it to 0 }
    }

    val returnState = rememberFileListReturnState(
        "folder:$folder:$query:$sort:$filter", rows.map { it.first.path },
        if (query.isNotBlank()) !searching && searchMessage != null
        else folder?.let { it in state.children } ?: state.roots.isNotEmpty(),
    )
    val listState = returnState.list
    LaunchedEffect(restoreZipPosition, folder, state.children, rows.size, searching) {
        if (restoreZipPosition && archive == null && folder in state.children && (query.isBlank() || !searching && searchMessage != null)) {
            if (rows.isNotEmpty()) listState.scrollToItem(zipReturnIndex.coerceAtMost(rows.lastIndex), zipReturnOffset)
            restoreZipPosition = false
        }
    }
    var previewPath by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    previewPath?.let { path -> FolderImageViewer(File(path)) { previewPath = null } }
    fun openFile(file: File) {
        folderFocus.clearFocus()
        if (com.tools123.epubreader.data.library.DeviceFileWalk.isImage(file.name)) {
            onImageOpened(file)
            previewPath = file.path
            return
        }
        if (file.extension.equals("zip", true) && archive == null) {
            zipReturnIndex = listState.firstVisibleItemIndex
            zipReturnOffset = listState.firstVisibleItemScrollOffset
        }
        returnState.capture()
        onOpen(file)
    }
    val rowsByPath = remember(rows) { rows.associateBy { it.first.path } }
    val displayedRows = returnState.keys.mapNotNull(rowsByPath::get)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())) {
            TextButton(onClick = { if (archive != null) onCloseArchive() else openFolder(rootPath) }) { Text(if (archive != null) uiText(com.tools123.epubreader.R.string.zip_back_archive) else "/") }
            if (archive != null) {
                TextButton(onClick = { openFolder(archive.root) }) { Text(archive.archiveName) }
                var path = archive.root
                folder?.removePrefix(archive.root)?.split('/')?.filter { it.isNotEmpty() }?.forEach { segment ->
                    path += "/$segment"
                    val target = path
                    TextButton(onClick = { openFolder(target) }) { Text("› $segment") }
                }
            }
            val root = state.roots.firstOrNull { folder == it.path || folder?.startsWith(it.path + File.separator) == true }
            if (root != null) {
                var path = root.path
                folder!!.removePrefix(root.path).split('/').filter { it.isNotEmpty() }.forEach { segment ->
                    path += "/$segment"
                    val target = path
                    TextButton(onClick = { openFolder(target) }) { Text("› $segment") }
                }
            }
        }
        if (readOnly) Text(uiText(com.tools123.epubreader.R.string.zip_read_only_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            val hint = uiText(com.tools123.epubreader.R.string.ui_search_file_names)
            BasicTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f).semantics { contentDescription = hint },
                decorationBox = { input ->
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                        .heightIn(min = 38.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(Tools123Icons.search), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            input()
                        }
                        if (query.isNotEmpty()) Icon(painterResource(Tools123Icons.close),
                            uiText(com.tools123.epubreader.R.string.action_clear),
                            Modifier.clickable { query = "" }.padding(4.dp).size(18.dp))
                    }
                },
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { goUp() }, enabled = folder != rootPath) { Text(uiText(com.tools123.epubreader.R.string.ui_parent_folder)) }
        }
        if (folder == null && query.isBlank()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp)) {
                val shortcuts = (listOf(File(Environment.getExternalStorageDirectory(), "Download").path, File(Environment.getExternalStorageDirectory(), "Documents").path) + pins.sorted()).distinct()
                shortcuts.forEach { path -> TextButton(onClick = { openFolder(path) }) { Text(if (path in pins) "★ ${File(path).name}" else File(path).name) } }
            }
        }
        if (searching || searchMessage != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (searching) uiText(com.tools123.epubreader.R.string.file_search_progress, results.size) else searchMessage.orEmpty(),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (searching) TextButton(onClick = { searchStop?.set(true) }) { Text(uiText(com.tools123.epubreader.R.string.action_stop)) }
        }
        if (!state.access && !readOnly) {
            Text(uiText(com.tools123.epubreader.R.string.file_access_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            Tools123TextButton(label = uiText(com.tools123.epubreader.R.string.file_allow_access), onClick = {
                com.tools123.epubreader.ui.tools.openAllFilesAccess(context)
            })
        }
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
            if (folder in state.loading && rows.isEmpty()) item { Text(uiText(com.tools123.epubreader.R.string.ui_reading), Modifier.padding(16.dp)) }
            state.errors[folder]?.let { error -> item {
                Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { folder?.let(vm::retry) }) { Text(uiText(com.tools123.epubreader.R.string.action_retry)) }
            } }
            if (folder != null && rows.isEmpty() && folder !in state.loading && folder !in state.errors && query.isBlank()) item {
                Text(if (filter == null) uiText(com.tools123.epubreader.R.string.ui_empty_folder) else uiText(com.tools123.epubreader.R.string.ui_no_matching_files_in_this_folder), Modifier.padding(16.dp))
            }
            items(displayedRows, key = { it.first.path }) { (entry, depth) ->
                if (entry.directory) LaunchedEffect(entry.path, state.revision) { vm.countFiles(entry.path) }
                Column(Modifier.padding(start = (depth.coerceAtMost(4) * 10).dp)) {
                    Row(Modifier.fillMaxWidth().clickable { if (entry.directory) openFolder(entry.path) else openFile(File(entry.path)) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (entry.directory) Icon(painterResource(Tools123Icons.folder), null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                        else DeviceFileIcon(entry.name, Modifier.size(36.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis)
                            Text(if (query.isNotBlank()) File(entry.path).parent.orEmpty() else if (entry.directory) {
                                when {
                                    entry.path !in state.fileCounts -> uiText(com.tools123.epubreader.R.string.ui_counting)
                                    state.fileCounts[entry.path] == null -> uiText(com.tools123.epubreader.R.string.file_count_unavailable)
                                    else -> uiText(com.tools123.epubreader.R.string.file_count, state.fileCounts[entry.path] ?: 0)
                                }
                            } else "${File(entry.path).extension.uppercase()} · ${ShelfFiles.formatBytes(entry.bytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        if (entry.directory) Icon(painterResource(Tools123Icons.chevronRight), contentDescription = uiText(com.tools123.epubreader.R.string.ui_open_folder), modifier = Modifier.size(20.dp))
                        if (!readOnly) Box {
                            var menu by remember(entry.path) { mutableStateOf(false) }
                            val actionsLabel = uiText(com.tools123.epubreader.R.string.ui_file_actions)
                            Spacer(Modifier.size(44.dp).semantics { contentDescription = actionsLabel }
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { menu = true })
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (!entry.directory) DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.ui_open_file)) }, onClick = { menu = false; openFile(File(entry.path)) })
                                if (entry.directory) {
                                    DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.file_browse_here)) }, onClick = { menu = false; openFolder(entry.path) })
                                    DropdownMenuItem(text = { Text(if (entry.path in pins) uiText(com.tools123.epubreader.R.string.ui_unpin_folder) else uiText(com.tools123.epubreader.R.string.file_pin_folder)) }, onClick = {
                                        menu = false; pins = if (entry.path in pins) pins - entry.path else pins + entry.path
                                        prefs.edit().putStringSet("pins", pins).apply()
                                    })
                                } else DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.ui_show_containing_folder)) }, onClick = { menu = false; File(entry.path).parent?.let(::openFolder) })
                                if(!entry.directory && com.tools123.epubreader.data.library.ChatFileOperation.entries.any {it.supports(entry.name)}) DropdownMenuItem(text={Text(uiText(com.tools123.epubreader.R.string.batch_convert_menu))},onClick={menu=false;onConvert(File(entry.path))})
                                DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.ui_details)) }, onClick = { menu = false; details = entry })
                                if (!entry.directory && File(entry.path).extension.lowercase() in com.tools123.epubreader.data.library.FileAiContent.textExtensions + setOf("docx", "xlsx", "pptx", "html"))
                                    DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.file_ai_actions)) }, onClick = { menu = false; onAi(File(entry.path)) })
                            }
                        }
                    }

                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(uiText(com.tools123.epubreader.R.string.ui_folders), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(12.dp))
            Text(uiText(com.tools123.epubreader.R.string.file_total_count, rows.count { !it.first.directory }), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    details?.let { entry ->
        com.tools123.epubreader.ui.design.Tools123Sheet(onDismiss = { details = null }) {
            FileDetailsContent(entry.name, entry.path, entry.modified, entry.bytes.takeUnless { entry.directory },
                directory = entry.directory, onDismiss = { details = null })
        }
    }

}
