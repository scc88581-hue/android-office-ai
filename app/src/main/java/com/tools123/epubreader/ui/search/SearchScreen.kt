package com.tools123.epubreader.ui.search

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.designMetrics

/**
 * Finding one string through one book.
 *
 * The field sits under the bar so the query stays visible while the list scrolls, and a hit names its
 * chapter above the line it came from.
 */
@Composable
fun SearchScreen(
    bookId: String,
    container: AppContainer,
    onBack: (() -> Unit)?,
    onJump: (String) -> Unit,
) {
    val vm: SearchViewModel = viewModel(
        factory = SearchViewModel.factory(container.search, container.uiText, bookId),
    )
    val state by vm.state.collectAsState()
    val m = designMetrics()

    Tools123Page(
        topBar = {
            Column {
                if (onBack != null) Tools123BackBar(
                    title = stringResource(R.string.search_action),
                    onBack = onBack,
                )
                Tools123Field(
                    value = state.query,
                    onValueChange = vm::updateQuery,
                    label = stringResource(R.string.search_hint),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = m.gutter, vertical = m.gapTight),
                    leadingIcon = Tools123Icons.search,
                    imeAction = ImeAction.Search,
                    onSearch = vm::search,
                    trailing = {
                        if (state.query.isNotEmpty()) {
                            Tools123IconAction(
                                icon = Tools123Icons.clear,
                                description = stringResource(R.string.action_clear),
                                onClick = vm::clearQuery,
                            )
                        }
                    },
                )
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                if (state.status.isNotBlank()) Text(state.status, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(m.gutter))
                if (state.searching) com.tools123.epubreader.ui.design.Tools123TextButton(stringResource(R.string.search_stop), onClick = vm::cancel)
            }
            items(state.hits) { hit ->
                Tools123Row(
                    title = hit.chapterTitle,
                    meta = hit.snippet,
                    onClick = { onJump(if (hit.chapterHref.startsWith("@page:")) hit.chapterHref + "#y=" + (hit.pageY ?: 0f) else hit.chapterHref + "#bookmarkAt=" + org.json.JSONObject()
                        .put("searchOffset", hit.sourceOffset).put("searchText", hit.matchedText).put("ratio", hit.ratio)) },
                )
            }
            if (state.hasMore && !state.searching) item {
                com.tools123.epubreader.ui.design.Tools123TextButton(stringResource(R.string.search_more, state.hits.size), onClick = vm::loadMore)
            }
            if (state.searching) {
                item {
                    Text(
                        stringResource(R.string.search_searching),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(m.gutter),
                    )
                }
            }
            state.error?.let { message ->
                item {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(m.gutter),
                    )
                }
            }
            if (state.searched && !state.searching && state.error == null && state.hits.isEmpty()) {
                item {
                    Tools123EmptyState(
                        icon = Tools123Icons.search,
                        title = stringResource(R.string.search_no_results),
                    )
                }
            }
        }
    }
}
