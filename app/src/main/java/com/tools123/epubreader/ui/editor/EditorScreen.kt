package com.tools123.epubreader.ui.editor

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.designMetrics

/**
 * The text inside one chapter, editable.
 *
 * Saving writes the chapter back into the book's own contents list, which is why the bar keeps the action
 * in plain sight and the layout warning stays above the field.
 */
@Composable
fun EditorScreen(
    bookId: String,
    container: AppContainer,
    onBack: () -> Unit,
) {
    val vm: EditorViewModel = viewModel(factory = EditorViewModel.factory(container, bookId))
    val state by vm.state.collectAsState()
    val m = designMetrics()
    val context = LocalContext.current
    val codeMirror = remember(bookId) { CodeMirrorController() }
    var preview by remember(bookId) { mutableStateOf(false) }
    var ready by remember(bookId) { mutableStateOf(false) }
    var dirty by remember(bookId) { mutableStateOf(false) }
    var editRevision by remember(bookId) { mutableStateOf(0L) }
    var savingRevision by remember(bookId) { mutableStateOf(-1L) }
    var exporting by remember(bookId) { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    fun leave() { if (dirty) confirmLeave = true else onBack() }
    BackHandler { leave() }
    LaunchedEffect(state.message) { if (state.message != null && editRevision == savingRevision) dirty = false }

    Tools123Page(
        topBar = {
            Tools123BackBar(
                title = state.title.ifBlank { stringResource(R.string.editor_title) },
                onBack = { leave() },
                actionContent = {
                    Tools123TextButton(
                        label = stringResource(R.string.action_save),
                        onClick = {
                            savingRevision = editRevision
                            if (state.textFile) { exporting = true; codeMirror.export { vm.update(it); vm.save(); exporting = false } }
                            else vm.save()
                        },
                        enabled = !state.loading && !state.saving && !exporting && (!state.textFile || ready),
                        icon = Tools123Icons.check,
                    )
                },
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = m.gutter, vertical = m.gapTight),
        ) {
            if (state.warnLayout) {
                Text(
                    stringResource(R.string.editor_layout_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = m.gapTight),
                )
            }
            if (state.loading) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Tools123Spinner()
                }
            } else if (state.textFile) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    if (state.markdown) Tools123TextButton(if (preview) uiText(com.tools123.epubreader.R.string.ui_edit_source) else uiText(com.tools123.epubreader.R.string.ui_formatted_preview), { preview = !preview; codeMirror.preview(preview) }, enabled = ready)
                    Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_undo), { codeMirror.action("undo") }, enabled = ready && !state.saving && !preview)
                    Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_redo), { codeMirror.action("redo") }, enabled = ready && !state.saving && !preview)
                    Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_find_replace), { codeMirror.action("search") }, enabled = ready && !state.saving && !preview)
                    Text("UTF-8", modifier = Modifier.padding(m.gap), style = MaterialTheme.typography.labelSmall)
                }
                CodeMirrorEditor(codeMirror, state.text, state.markdown, !state.saving && !exporting,
                    onDirty = { editRevision++; dirty = true }, onReady = { ready = true }, onError = {
                        exporting = false
                        android.util.Log.e("TextEditor", it)
                        android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
                    }, modifier = Modifier.fillMaxWidth().weight(1f))
            } else {
                Tools123Field(
                    value = state.text,
                    onValueChange = { editRevision++; dirty = true; vm.update(it) },
                    label = stringResource(R.string.editor_hint),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    singleLine = false,
                    minLines = 6,
                )
            }
        }
    }

    if (confirmLeave) Tools123Dialog(onDismiss = { confirmLeave = false }, title = uiText(com.tools123.epubreader.R.string.ui_discard_unsaved_changes),
        confirmLabel = uiText(com.tools123.epubreader.R.string.ui_leave), onConfirm = onBack, dismissLabel = uiText(com.tools123.epubreader.R.string.ui_keep_editing))

    state.message?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeMessage,
            title = stringResource(R.string.shelf_saved_copy),
            message = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeMessage,
        )
    }
    LaunchedEffect(state.error) {
        state.error?.let { message ->
            android.util.Log.e("TextEditor", message)
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            vm.consumeError()
        }
    }
}
