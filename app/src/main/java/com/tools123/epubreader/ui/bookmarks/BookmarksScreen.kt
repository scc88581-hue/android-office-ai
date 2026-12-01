package com.tools123.epubreader.ui.bookmarks

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123RowAction
import com.tools123.epubreader.ui.design.Tools123TopBar

/**
 * Every bookmark the app holds, newest library order first.
 *
 * The book's name sits above the saved line, and removing one is a row action so the row itself stays
 * free to open the place it points at.
 */
@Composable
fun BookmarksScreen(
    container: AppContainer,
    onOpen: (bookId: String, chapterHref: String) -> Unit,
) {
    val vm: BookmarksViewModel = viewModel(factory = BookmarksViewModel.factory(container))
    val state by vm.state.collectAsState()

    Tools123Page(
        topBar = { Tools123TopBar(title = stringResource(R.string.nav_bookmarks)) },
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (!state.loading && state.items.isEmpty()) {
                item {
                    Tools123EmptyState(
                        icon = Tools123Icons.bookmark,
                        title = stringResource(R.string.bookmarks_empty),
                    )
                }
            }
            items(state.items, key = { it.id }) { row ->
                Tools123Row(
                    title = row.bookTitle,
                    meta = row.excerpt,
                    onClick = { onOpen(row.bookId, row.chapterHref) },
                    actions = listOf(
                        Tools123RowAction(
                            icon = Tools123Icons.trash,
                            label = stringResource(R.string.bookmarks_remove),
                            onClick = { vm.remove(row.id) },
                            tint = MaterialTheme.colorScheme.error,
                        ),
                    ),
                )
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
