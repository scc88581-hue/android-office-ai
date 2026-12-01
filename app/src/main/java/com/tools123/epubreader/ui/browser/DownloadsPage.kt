package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.ui.i18n.uiText

import android.app.DownloadManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.*

@Composable
internal fun DownloadsPage(container: AppContainer, back: () -> Unit, read: (String) -> Unit) {
    val ctx = LocalContext.current
    val files = remember { DownloadFiles(ctx) }
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<DownloadItem>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<DownloadItem?>(null) }
    var proposed by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf<DownloadItem?>(null) }
    LaunchedEffect(refresh) {
        try {
            do {
                val result = withContext(Dispatchers.IO) { files.list() }
                rows = result
                if (result.none { it.active }) break
                delay(1200)
            } while (isActive)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.localizedMessage }
    }
    fun runAction(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: uiText(com.tools123.epubreader.R.string.label_operation_failed) }
            finally { busy = null; refresh++ }
        }
    }
    Tools123Page(topBar = { Tools123BackBar(title = uiText(com.tools123.epubreader.R.string.browser_manage_downloads), onBack = back) }) {
        Column(Modifier.fillMaxSize()) {
            busy?.let { Text(it, Modifier.padding(16.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (rows?.isEmpty() == true) Tools123EmptyState(icon = Tools123Icons.download, title = uiText(com.tools123.epubreader.R.string.label_no_browser_downloads_yet))
            LazyColumn {
                items(rows.orEmpty(), key = { it.id }) { item ->
                    var menu by remember { mutableStateOf(false) }
                    val state = when (item.status) {
                        DownloadManager.STATUS_SUCCESSFUL -> uiText(com.tools123.epubreader.R.string.label_downloaded)
                        DownloadManager.STATUS_FAILED -> uiText(com.tools123.epubreader.R.string.label_download_failed)
                        DownloadManager.STATUS_PAUSED -> uiText(com.tools123.epubreader.R.string.label_paused)
                        DownloadManager.STATUS_RUNNING -> uiText(com.tools123.epubreader.R.string.label_downloading)
                        else -> uiText(com.tools123.epubreader.R.string.label_waiting_to_download)
                    }
                    Tools123Row(title = item.name, meta = "$state · " + Formatter.formatShortFileSize(ctx, item.bytes.coerceAtLeast(0)),
                        trailing = { Box {
                            Tools123IconAction(icon = Tools123Icons.dots, description = uiText(com.tools123.epubreader.R.string.download_more_actions, item.name), onClick = { menu = true })
                            DropdownMenu(menu, { menu = false }) {
                                val uri = item.uri
                                val format = BookFormats.fromFileName(item.name)
                                if (uri != null && format != null && format != BookFormat.ZIP) DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.label_read)) }, onClick = {
                                    menu = false
                                    runAction(uiText(com.tools123.epubreader.R.string.label_opening_file)) {
                                        val saved = files.book(item.id)?.let { container.books.book(it) }
                                        val book = saved ?: container.importer.importFromUri(uri, item.name).book.also { files.rememberBook(item.id, it.id) }
                                        read(book.id)
                                    }
                                })
                                if (uri != null) DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.shelf_menu_rename)) }, onClick = { menu = false; proposed = item.name; rename = item })
                                DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.translation_cache_delete)) }, onClick = { menu = false; delete = item })
                            }
                        } })
                }
            }
        }
    }
    rename?.let { item -> Tools123Dialog(onDismiss = { rename = null }, title = uiText(com.tools123.epubreader.R.string.shelf_menu_rename), confirmLabel = uiText(com.tools123.epubreader.R.string.action_save),
        confirmEnabled = proposed.isNotBlank(), onConfirm = { rename = null; runAction(uiText(com.tools123.epubreader.R.string.label_renaming)) { withContext(Dispatchers.IO) { files.rename(item, proposed.trim()) } } },
        dismissLabel = uiText(com.tools123.epubreader.R.string.action_cancel), onDialogDismiss = { rename = null }) {
        OutlinedTextField(proposed, { proposed = it }, singleLine = true, label = { Text(uiText(com.tools123.epubreader.R.string.tools_image_pdf_name)) })
    } }
    delete?.let { item -> Tools123Dialog(onDismiss = { delete = null }, title = uiText(com.tools123.epubreader.R.string.label_delete_downloaded_file), message = item.name,
        confirmLabel = uiText(com.tools123.epubreader.R.string.translation_cache_delete), destructive = true, onConfirm = { delete = null; runAction(uiText(com.tools123.epubreader.R.string.label_deleting)) { withContext(Dispatchers.IO) { files.delete(item) } } },
        dismissLabel = uiText(com.tools123.epubreader.R.string.action_cancel), onDialogDismiss = { delete = null }) }
    message?.let { Tools123Dialog(title = uiText(com.tools123.epubreader.R.string.browser_manage_downloads), message = it, onDismiss = { message = null }, confirmLabel = uiText(com.tools123.epubreader.R.string.label_ok), onConfirm = { message = null }) }
}
