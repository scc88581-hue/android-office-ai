package com.tools123.epubreader.ui.notes

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123RowAction
import com.tools123.epubreader.ui.design.designMetrics

/**
 * The notes and bookmarks of one book.
 *
 * A row opens the place the mark was made; deleting is the row's own action, so the two never compete for
 * the same tap.
 */
@Composable
fun NotesScreen(
    bookId: String,
    container: AppContainer,
    onBack: () -> Unit,
    onJump: (String) -> Unit,
) {
    Tools123Page(
        topBar = { Tools123BackBar(title = stringResource(R.string.notes_title), onBack = onBack) },
    ) {
        BookNotesList(bookId, container, onJump = onJump)
    }
}

@Composable
internal fun BookNotesList(bookId: String, container: AppContainer, bookmarks: Boolean = false, onChanged: () -> Unit = {}, onJump: (String) -> Unit) {
    val vm: NotesViewModel = viewModel(
        key = "annotations:$bookId", factory = NotesViewModel.factory(container.annotations, container.uiText, bookId),
    )
    LaunchedEffect(vm) { vm.load() }
    val state by vm.state.collectAsState()
    var editing by remember { mutableStateOf<com.tools123.epubreader.data.db.AnnotationEntity?>(null) }
    val rows = state.items.filter { it.isBookmark == bookmarks }
    editing?.let { note ->
        NoteEditorDialog(note.selectedText, note.note, onJump = { editing = null; onJump(note.readerLocation()) }, onDismiss = { editing = null }, onSave = { title, body ->
            container.annotations.save(note.copy(selectedText = title, note = body)); vm.load(); onChanged()
        })
    }
    val m = designMetrics()

    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.id }) { item ->
            val where = if (item.note.isNotBlank()) {
                "${item.note.take(80)} · ${item.chapterHref}"
            } else {
                item.chapterHref
            }
            Tools123Row(
                title = if (item.isBookmark) {
                    stringResource(R.string.notes_bookmark_prefix, item.selectedText)
                } else {
                    item.selectedText.take(60)
                },
                meta = where,
                onClick = { if (item.isBookmark) onJump(item.readerLocation()) else editing = item },
                actions = listOf(
                    Tools123RowAction(
                        icon = Tools123Icons.trash,
                        label = stringResource(R.string.action_delete),
                        onClick = { vm.delete(item.id, onChanged) },
                        tint = MaterialTheme.colorScheme.error,
                    ),
                ),
            )
        }
        if (state.loading) {
            item {
                Text(
                    stringResource(R.string.notes_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(m.gutter),
                )
            }
        }
        if (!state.loading && rows.isEmpty()) {
            item {
                Tools123EmptyState(
                    icon = if (bookmarks) Tools123Icons.bookmark else Tools123Icons.notePage,
                    title = stringResource(if (bookmarks) R.string.bookmarks_empty else R.string.notes_empty),
                )
            }
        }
        state.error?.let { error ->
            item {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(m.gutter),
                )
            }
        }
    }
}
