package com.tools123.epubreader.ui.tools

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.data.repo.OcrCopyStatus
import com.tools123.epubreader.data.library.TrashStore
import com.tools123.epubreader.R
import com.tools123.epubreader.data.pdf.RemotePdfTask
import com.tools123.epubreader.data.pdf.RemotePdfTasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun remoteState(state:String) = stringResource(when(state) {
    "queued" -> R.string.remote_pdf_queued
    "running" -> R.string.remote_pdf_running
    "done", "delivered" -> R.string.ui_completed
    "cancelled" -> R.string.ui_stopped
    "failed" -> R.string.ui_failed
    "expired" -> R.string.remote_pdf_expired
    else -> R.string.remote_pdf_upload
})

@Composable
internal fun RemotePdfDialog(initial:RemotePdfTask,close:()->Unit, export:((Boolean, Boolean)->Unit)?=null,retry:(()->Unit)?=null,title:String=initial.file.name) {
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var task by remember(initial.id) { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf<String?>(null) }
    val conversions = com.tools123.epubreader.Tools123ReaderApp.instance.container.conversions
    val revision by TrashStore.get(c).changes.collectAsState()
    val copy by produceState<com.tools123.epubreader.data.repo.OcrCopy?>(null, initial.id, revision) {
        value = conversions.ocrCopy(initial.id)
    }
    val saved = copy?.status == OcrCopyStatus.AVAILABLE
    val removed = copy?.status in listOf(OcrCopyStatus.IN_TRASH, OcrCopyStatus.MISSING)
    var stopping by remember { mutableStateOf(false) }
    val active by RemotePdfTasks.uploadProgress.collectAsState()
    val upload=active?.takeIf { it.file==task.file && task.state=="upload" }
    LaunchedEffect(initial.id,stopping) {
        if (!stopping && task.state in listOf("upload","running","queued")) while (true) {
            try { task=RemotePdfTasks.refresh(c,task); error=null }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { error=e.localizedMessage }
            if (task.state !in listOf("upload","running","queued")) break
            delay(2500)
        }
    }
    LaunchedEffect(preview,selected) {
        text=null
        if (preview) try {
            val rows=RemotePdfTasks.page(c,task,selected).getJSONArray("lines")
            text=(0 until rows.length()).joinToString("\n") { rows.getJSONArray(it).getString(4) }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { text=e.localizedMessage }
    }
    AlertDialog(onDismissRequest=close,title={ Text(title) },text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if (upload!=null) PdfUploadIndicator(upload.sent,upload.total) else {
                Text("PDF OCR · "+remoteState(task.state)+" · ${task.done}/${task.total}")
                LinearProgressIndicator(progress={ task.done.toFloat()/task.total.coerceAtLeast(1) },modifier=Modifier.fillMaxWidth())
            }
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            if (removed) {
                Text(stringResource(if (copy?.status == OcrCopyStatus.IN_TRASH) R.string.ocr_copy_in_bin else R.string.ocr_copy_missing))
            }
            if (copy != null && !removed && !saved && task.state in listOf("running","done") && task.done>0) TextButton(onClick={ preview=!preview }) { Text(stringResource(R.string.pdf_ocr_preview)) }
            if (!removed && preview && task.done>0) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(enabled=selected>0,onClick={selected--}) { Text("◀") }
                    Text(stringResource(R.string.search_page_number,selected+1))
                    TextButton(enabled=selected+1<task.done,onClick={selected++}) { Text("▶") }
                }
                SelectionContainer { Text(text?.ifBlank { stringResource(R.string.pdf_ocr_empty_page) } ?: "…",
                    Modifier.heightIn(max=240.dp).verticalScroll(rememberScrollState())) }
            }
            if (task.state in listOf("queued","running")) TextButton(enabled=!stopping,onClick={
                stopping=true
                scope.launch {
                    try { task=RemotePdfTasks.cancel(c,task) }
                    catch(e:CancellationException) { throw e }
                    catch(e:Exception) { error=e.localizedMessage }
                    finally { stopping=false }
                }
            }) { Text(stringResource(R.string.remote_pdf_cancel)) }
        }
    },dismissButton={ TextButton(onClick=close) { Text(stringResource(R.string.action_back)) } },
    confirmButton={
        if (copy != null && (saved || task.state in listOf("done","expired","delivered")) && export!=null) TextButton(onClick={ if (saved || (!removed && task.state == "done") || (!removed && task.state == "delivered")) export(true, false) else export(false, true) }) {
            Text(stringResource(when {
                saved -> R.string.ui_view_result
                removed -> R.string.ocr_recreate_copy
                else -> R.string.remote_pdf_save
            }))
        }
        if (task.state in listOf("expired","failed","cancelled","upload") && retry!=null)
            TextButton(onClick=retry) { Text(stringResource(R.string.action_retry)) }
    })
}
