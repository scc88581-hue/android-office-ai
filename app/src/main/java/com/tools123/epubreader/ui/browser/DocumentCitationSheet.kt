package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.CitationView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentCitationSheet(view: CitationView, close: () -> Unit, navigate: (Int) -> Unit) {
    val state=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(onDismissRequest=close,sheetState=state) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).navigationBarsPadding()) {
            Text(stringResource(R.string.chat_doc_source),Modifier.padding(horizontal=20.dp),style=MaterialTheme.typography.titleLarge)
            Text(view.name,Modifier.padding(horizontal=20.dp,vertical=8.dp),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.chat_doc_snapshot_note),Modifier.padding(horizontal=20.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            key(view.source,view.selected) {
                val list=rememberLazyListState(initialFirstVisibleItemIndex=view.excerpts.indexOfFirst { it.id==view.selected }.coerceAtLeast(0))
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    items(view.excerpts,key={ it.id }) { row ->
                        val selected=row.id==view.selected
                        val location=listOfNotNull(
                            row.page?.let { stringResource(R.string.chat_doc_page,it) },
                            row.section.takeIf(String::isNotBlank),
                            row.table?.let { stringResource(R.string.chat_doc_table,it,row.row ?: 1) },
                            row.paragraph.takeIf { it>0 }?.let { stringResource(R.string.chat_doc_paragraph,it) },
                            row.line?.let { stringResource(R.string.chat_doc_line,it) },
                            stringResource(R.string.chat_doc_range,row.start+1,row.end)
                        ).joinToString(" · ")
                        Surface(shape=MaterialTheme.shapes.medium,color=if(selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text("[${row.id}] $location",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(10.dp))
                                SelectionContainer { Text(row.text,style=MaterialTheme.typography.bodyLarge) }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick={ navigate(view.selected-1) },enabled=view.selected>1) { Text(stringResource(R.string.chat_doc_previous)) }
                TextButton(onClick=close) { Text(stringResource(R.string.chat_doc_close)) }
                TextButton(onClick={ navigate(view.selected+1) },enabled=view.selected<view.total) { Text(stringResource(R.string.chat_doc_next)) }
            }
        }
    }
}
