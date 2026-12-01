package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.ui.i18n.uiText

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tools123.epubreader.data.repo.TaskHistoryEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TaskHistoryDetail(entry: TaskHistoryEntry, sourceExists: Boolean, onDismiss: () -> Unit, onOpenSource: () -> Unit, onRetry: () -> Unit, openResult: Boolean = false) {
    var showDetails by remember(entry.id) { mutableStateOf(!openResult) }
    val context = LocalContext.current
    var preview by remember(entry.id) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var opening by remember(entry.id) { mutableStateOf(openResult) }
    val result = entry.resultPath?.let(::File)?.takeIf { it.isFile }
    LaunchedEffect(opening) {
        if (!opening || result == null) return@LaunchedEffect
        try {
            preview = withContext(Dispatchers.IO) {
                result.bufferedReader().use { reader ->
                    val buffer = CharArray(200_001)
                    var count = 0
                    while (count < buffer.size) {
                        val read = reader.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        count += read
                    }
                    String(buffer, 0, count.coerceAtMost(200_000)) + if (count > 200_000) "\n\n预览到此结束，分享可获取完整文件。" else ""
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: Exception) { error = "无法读取结果：${e.message}" }
        finally { opening = false }
    }
    val status = translationHistoryFilter(entry.status)
    val statusLabel = uiText(if (entry.status == "未完成") com.tools123.epubreader.R.string.ui_incomplete else status.label)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { TextButton(onClick = onDismiss) { Text(uiText(com.tools123.epubreader.R.string.action_back)) }; Text(entry.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f)) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) uiText(com.tools123.epubreader.R.string.ui_hide_task_details) else "任务详情 · $statusLabel") }
                    if (showDetails) {
                    Text("$statusLabel · ${entry.language} · ${entry.done}/${entry.total}")
                    val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                    if (entry.startedAt > 0 && entry.status == "进行中") Text("开始：${date.format(java.util.Date(entry.startedAt))}")
                    else if (entry.startedAt > 0) Text("开始：${date.format(java.util.Date(entry.startedAt))}\n结束：${date.format(java.util.Date(entry.finishedAt))}\n用时：${((entry.finishedAt - entry.startedAt) / 1000).coerceAtLeast(0)} 秒")
                    entry.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!sourceExists) Text(uiText(com.tools123.epubreader.R.string.ui_the_source_file_is_unavailable_saved_results_can_still_be_opened))
                    if (result == null && status == TaskHistoryFilter.COMPLETED) Text(uiText(com.tools123.epubreader.R.string.ui_no_separate_result_file_open_the_source_to_view_or_export_the_tra))
                    if (status != TaskHistoryFilter.COMPLETED) Text(uiText(com.tools123.epubreader.R.string.ui_resuming_keeps_completed_content_and_translates_only_missing_para), style = MaterialTheme.typography.bodySmall)
                    if (sourceExists) TextButton(onClick = onOpenSource) { Text(uiText(com.tools123.epubreader.R.string.ui_open_source_file)) }
                    if (sourceExists && status != TaskHistoryFilter.COMPLETED && status != TaskHistoryFilter.ACTIVE) Button(onClick = onRetry) { Text(uiText(com.tools123.epubreader.R.string.ui_resume_retry_incomplete_content)) }
                    }
                    if (result != null) {
                        Row {
                            if (preview == null) Button(onClick = { opening = true }, enabled = !opening) { Text(if (opening) uiText(com.tools123.epubreader.R.string.ui_reading) else uiText(com.tools123.epubreader.R.string.ui_open_result)) }
                            TextButton(onClick = {
                                runCatching {
                                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", result)
                                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    context.startActivity(Intent.createChooser(intent, uiText(com.tools123.epubreader.R.string.ui_share_translation)))
                                }.onFailure { error = "无法分享结果：${it.message}" }
                            }) { Text(uiText(com.tools123.epubreader.R.string.ui_share_result)) }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    preview?.let { SelectionContainer { Text(it) } }
                }
            }
        }
    }
}
