package com.tools123.epubreader.ui.notes

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun NoteEditorDialog(initialTitle: String = "", initialBody: String = "", onJump: (() -> Unit)? = null, onDismiss: () -> Unit, onSave: suspend (String, String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var body by rememberSaveable { mutableStateOf(initialBody) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Tools123Dialog(onDismiss = onDismiss, title = if (initialBody.isBlank()) "添加笔记" else "编辑笔记",
        confirmLabel = uiText(com.tools123.epubreader.R.string.action_save), confirmEnabled = !saving && title.isNotBlank() && body.isNotBlank(),
        dismissLabel = uiText(com.tools123.epubreader.R.string.action_cancel), onDialogDismiss = onDismiss, onConfirm = {
            saving = true
            scope.launch {
                try { onSave(title.trim(), body.trim()); onDismiss() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = "保存失败：${e.message.orEmpty()}" }
                finally { saving = false }
            }
        }, content = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Tools123Field(value = title, onValueChange = { title = it }, label = "标题")
                Tools123Field(value = body, onValueChange = { body = it }, label = "正文", singleLine = false, minLines = 5)
                if (onJump != null) Tools123TextButton(uiText(com.tools123.epubreader.R.string.note_jump_source), onJump, enabled = !saving)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        })
}
