package com.tools123.epubreader.ui.tools

import com.tools123.epubreader.data.pdf.PdfProgress
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.pdf.PdfOcrPreview
import com.tools123.epubreader.data.pdf.RemotePdfTasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PdfUploadIndicator(sent: Long, total: Long, error: String? = null) {
    val fraction = if (total > 0) (sent.toDouble() / total).coerceIn(0.0,1.0) else 0.0
    val format = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    val percent = if (sent >= total && total > 0) 100 else (fraction * 100).toInt().coerceAtMost(99)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(error ?: stringResource(if (percent == 100) R.string.pdf_upload_confirming else R.string.remote_pdf_upload))
        LinearProgressIndicator(progress = { fraction.toFloat() },modifier = Modifier.fillMaxWidth())
        Text("${format.format(sent / 1048576.0)} / ${format.format(total / 1048576.0)} MiB · $percent%")
    }
}

@Composable
internal fun PdfOcrProgressDialog(progress: PdfProgress, preview: PdfOcrPreview?, cancel: () -> Unit) {
    val done = progress.done
    val total = progress.total
    val active by RemotePdfTasks.uploadProgress.collectAsState()
    val upload = active?.takeIf { it.file == preview?.source }
    var inspecting by remember { mutableStateOf(false) }
    var pages by remember(preview) { mutableStateOf(emptyList<Int>()) }
    var selected by remember(preview) { mutableStateOf<Int?>(null) }
    LaunchedEffect(preview, if (inspecting || pages.isEmpty()) done else -1) {
        pages = withContext(Dispatchers.IO) { preview?.pages().orEmpty() }
    }
    val page = selected ?: pages.lastOrNull()
    val pageContent by produceState<Pair<android.graphics.Bitmap, String>?>(null, preview, inspecting, page) {
        value = null
        if (inspecting && preview != null && page != null) value = withContext(Dispatchers.IO) {
            try { preview.load(page) }
            catch (_: java.io.IOException) { null }
        }
    }
    AlertDialog(
        onDismissRequest = { inspecting = false },
        title = { Text(stringResource(if (inspecting) R.string.pdf_ocr_preview else progress.stage)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (upload != null) {
                    PdfUploadIndicator(upload.sent,upload.total)
                } else if (total > 0) {
                    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    Text("$done / $total · ${100L * done / total}%")
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (progress.bytes > 0) Text(android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, progress.bytes))
                }
                if (inspecting && page != null) {
                    val position = pages.indexOf(page)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = position > 0, onClick = { selected = pages[position - 1] }) { Text("◀") }
                        Text(stringResource(R.string.search_page_number, page + 1))
                        TextButton(enabled = position in 0 until pages.lastIndex, onClick = { selected = pages[position + 1] }) { Text("▶") }
                    }
                    key(page) {
                        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                            pageContent?.let { content ->
                                Image(content.first.asImageBitmap(), null, Modifier.fillMaxWidth().height(175.dp))
                                HorizontalDivider()
                                SelectionContainer { Text(content.second.ifBlank { stringResource(R.string.pdf_ocr_empty_page) }) }
                            } ?: CircularProgressIndicator()
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.action_cancel)) } },
        confirmButton = {
            if (preview != null) TextButton(enabled = inspecting || pages.isNotEmpty(), onClick = {
                if (!inspecting) selected = pages.lastOrNull()
                inspecting = !inspecting
            }) { Text(stringResource(if (inspecting) R.string.action_back else R.string.pdf_ocr_preview)) }
        },
    )
}
