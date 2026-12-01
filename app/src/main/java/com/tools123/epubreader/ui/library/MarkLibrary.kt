package com.tools123.epubreader.ui.library

import com.tools123.epubreader.ui.notes.readerLocation
import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123Strip
import com.tools123.epubreader.ui.design.Tools123StripItem
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.shelf.FileTypeIcon
import com.tools123.epubreader.ui.shelf.ShelfFiles
import com.tools123.epubreader.ui.shelf.ShelfFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

enum class MarkKind { BOOKMARK, NOTE }

data class MarkRow(
    val id: String,
    val bookId: String,
    val bookTitle: String,
    val excerpt: String,
    val chapterHref: String,
    val format: BookFormat?,
    val createdAt: Long,
    val annotation: com.tools123.epubreader.data.db.AnnotationEntity? = null,
)

data class MarkListState(
    val items: List<MarkRow> = emptyList(),
    val loading: Boolean = true,
    val selecting: Boolean = false,
    val selected: Set<String> = emptySet(),
    val error: String? = null,
)

class MarkListViewModel(
    private val container: AppContainer,
    private val kind: MarkKind,
) : ViewModel() {
    private val _state = MutableStateFlow(MarkListState())
    val state: StateFlow<MarkListState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val books = container.books.books().associateBy { it.id }
                val source = if (kind == MarkKind.BOOKMARK) {
                    container.annotations.bookmarks()
                } else {
                    container.annotations.notes()
                }
                val rows = source.map { mark ->
                    val book = books[mark.bookId]
                    MarkRow(
                        id = mark.id,
                        bookId = mark.bookId,
                        bookTitle = book?.title ?: mark.bookId,
                        excerpt = if (kind == MarkKind.NOTE && mark.note.isNotBlank()) "${mark.selectedText}\n${mark.note}" else mark.selectedText.ifBlank { mark.chapterHref },
                        chapterHref = mark.chapterHref,
                        format = book?.documentFormat,
                        createdAt = mark.createdAt,
                        annotation = mark,
                    )
                }
                _state.update { it.copy(items = rows, loading = false, error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = container.uiText.reason(e)) }
            }
        }
    }

    fun startSelecting(id: String) {
        _state.update { it.copy(selecting = true, selected = it.selected + id) }
    }

    fun toggle(id: String) {
        _state.update { current ->
            val next = if (id in current.selected) current.selected - id else current.selected + id
            current.copy(selected = next)
        }
    }

    fun selectAll(ids: List<String>) {
        _state.update { it.copy(selecting = true, selected = ids.toSet()) }
    }

    fun exitSelecting() {
        _state.update { it.copy(selecting = false, selected = emptySet()) }
    }

    fun deleteSelected() {
        val ids = _state.value.selected.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                container.annotations.deleteAll(ids)
                _state.update { it.copy(selecting = false, selected = emptySet()) }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = container.uiText.reason(e)) }
            }
        }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        fun factory(container: AppContainer, kind: MarkKind): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    MarkListViewModel(container, kind) as T
            }
    }
}

private val markFilters = listOf(
    ShelfFilter.ALL,
    ShelfFilter.EPUB,
    ShelfFilter.TXT,
    ShelfFilter.MARKDOWN,
    ShelfFilter.PDF,
    ShelfFilter.WORD,
    ShelfFilter.EXCEL,
    ShelfFilter.PPT,
)

@Composable
fun MarkLibraryScreen(
    container: AppContainer,
    kind: MarkKind,
    searching: Boolean,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpen: (bookId: String, chapterHref: String) -> Unit,
    vm: MarkListViewModel = viewModel(factory = MarkListViewModel.factory(container, kind)),
) {
    val state by vm.state.collectAsState()
    var editing by remember { mutableStateOf<com.tools123.epubreader.data.db.AnnotationEntity?>(null) }
    editing?.let { note ->
        com.tools123.epubreader.ui.notes.NoteEditorDialog(note.selectedText, note.note, onJump = { editing = null; onOpen(note.bookId, note.readerLocation()) }, onDismiss = { editing = null }, onSave = { title, body ->
            container.annotations.save(note.copy(selectedText = title, note = body)); vm.refresh()
        })
    }
    val openNote: ((MarkRow) -> Unit)? = if (kind == MarkKind.NOTE) ({ row -> editing = row.annotation }) else null

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var query by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(state.selecting) { vm.exitSelecting() }
    val title = stringResource(if (kind == MarkKind.BOOKMARK) R.string.nav_bookmarks else R.string.nav_notes)
    val clock = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val m = designMetrics()

    if (searching) {
        val rows = state.items.filter {
            query.isBlank() || it.bookTitle.contains(query, true) || it.excerpt.contains(query, true)
        }
        Tools123Page(
            topBar = { Tools123BackBar(title = title, onBack = onBack) },
        ) {
            Column(Modifier.fillMaxSize()) {
                Tools123Field(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(R.string.shelf_search),
                    modifier = Modifier.fillMaxWidth().padding(m.gutter),
                    leadingIcon = Tools123Icons.search,
                )
                MarkRows(rows, clock = clock, onNote = openNote, selecting = false, selected = emptySet(), onOpen = onOpen, onToggle = {}, onLong = {})
            }
        }
        return
    }

    val pager = rememberPagerState { markFilters.size }
    val tabScope = rememberCoroutineScope()
    val visibleIds = state.items.filter { ShelfFiles.matches(it.format, markFilters[pager.currentPage]) }.map { it.id }

    Tools123Page(
        topBar = {
            Tools123TopBar(
                title = if (state.selecting) {
                    stringResource(R.string.marks_selected, state.selected.size)
                } else {
                    title
                },
                leadingContent = {
                    if (!state.selecting) {
                        Tools123IconAction(icon = Tools123Icons.arrowBack, description = uiText(com.tools123.epubreader.R.string.action_back), onClick = onBack)
                    }
                    if (state.selecting) {
                        Tools123IconAction(
                            icon = Tools123Icons.close,
                            description = stringResource(R.string.action_cancel),
                            onClick = vm::exitSelecting,
                        )
                    }
                },
                actionContent = {
                    if (state.selecting) {
                        Tools123IconAction(
                            icon = Tools123Icons.selectAll,
                            description = stringResource(R.string.shelf_select_all),
                            onClick = { vm.selectAll(visibleIds) },
                        )
                    } else {
                        Tools123IconAction(
                            icon = Tools123Icons.search,
                            description = stringResource(R.string.shelf_search),
                            onClick = onOpenSearch,
                        )
                        Tools123IconAction(
                            icon = Tools123Icons.gear,
                            description = stringResource(R.string.nav_settings),
                            onClick = onOpenSettings,
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (state.selecting) {
                Tools123CommandBar {
                    Tools123Button(
                        label = stringResource(R.string.marks_delete_selected),
                        onClick = vm::deleteSelected,
                        icon = Tools123Icons.trash,
                        enabled = state.selected.isNotEmpty(),
                        fill = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        height = 40.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                    Tools123TextButton(
                        label = stringResource(R.string.action_cancel),
                        onClick = vm::exitSelecting,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            Tools123Strip(
                items = markFilters.map { Tools123StripItem(stringResource(filterLabel(it))) },
                selectedIndex = pager.currentPage,
                onSelect = { index ->
                    if (pager.currentPage != index) {
                        tabScope.launch { pager.animateScrollToPage(index) }
                    }
                },
            )
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                val rows = state.items.filter { ShelfFiles.matches(it.format, markFilters[index]) }
                Box(Modifier.fillMaxSize()) {
                    if (!state.loading && rows.isEmpty()) {
                        Tools123EmptyState(
                            icon = if (kind == MarkKind.BOOKMARK) Tools123Icons.bookmark else Tools123Icons.notePage,
                            title = stringResource(
                                if (kind == MarkKind.BOOKMARK) R.string.bookmarks_empty else R.string.notes_empty,
                            ),
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        MarkRows(
                            rows = rows,
                            clock = clock,
                            selecting = state.selecting,
                            selected = state.selected,
                            onOpen = onOpen,
                            onNote = openNote,
                            onToggle = vm::toggle,
                            onLong = vm::startSelecting,
                        )
                    }
                }
            }
        }
    }

    state.error?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeError,
            title = stringResource(R.string.bookmarks_error_title),
            message = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeError,
            destructive = true,
        )
    }
}

@Composable
private fun MarkRows(
    rows: List<MarkRow>,
    onNote: ((MarkRow) -> Unit)? = null,
    clock: DateFormat,
    selecting: Boolean,
    selected: Set<String>,
    onOpen: (String, String) -> Unit,
    onToggle: (String) -> Unit,
    onLong: (String) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.id }) { row ->
            Tools123Row(
                title = if (onNote != null) row.annotation?.selectedText?.ifBlank { row.bookTitle } ?: row.bookTitle else row.bookTitle,
                meta = if (onNote != null) "${row.bookTitle} · ${row.annotation?.note.orEmpty()}" else row.excerpt,
                // The same file badge the shelf's list draws, so a mark reads as belonging to a book of
                // that kind before its name is read.
                leading = {
                    FileTypeIcon(
                        format = row.format,
                        modifier = Modifier.size(44.dp),
                    )
                },
                selection = if (selecting) (row.id in selected) to { onToggle(row.id) } else null,
                onClick = {
                    if (selecting) onToggle(row.id) else if (onNote != null) onNote(row) else onOpen(row.bookId, row.annotation?.readerLocation() ?: row.chapterHref)
                },
                onLongClick = { onLong(row.id) },
                trailing = {
                    Text(
                        text = clock.format(Date(row.createdAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                },
            )
        }
    }
}

private fun filterLabel(filter: ShelfFilter): Int = when (filter) {
    ShelfFilter.RECENT, ShelfFilter.FAVORITES, ShelfFilter.ALL -> R.string.shelf_filter_all
    ShelfFilter.EPUB -> R.string.shelf_filter_epub
    ShelfFilter.HTML -> R.string.shelf_filter_html
    ShelfFilter.TXT -> R.string.shelf_filter_txt
    ShelfFilter.MARKDOWN -> R.string.shelf_filter_markdown
    ShelfFilter.PDF -> R.string.shelf_filter_pdf
    ShelfFilter.WORD -> R.string.shelf_filter_word
    ShelfFilter.EXCEL -> R.string.shelf_filter_excel
    ShelfFilter.PPT -> R.string.shelf_filter_ppt
}
