package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.pdf.RemotePdfTask
import com.tools123.epubreader.data.pdf.PdfProgress
import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.pager.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.tools123.epubreader.ui.design.Tools123TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.repo.BookTask
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123RowAction
import com.tools123.epubreader.ui.design.Tools123Strip
import com.tools123.epubreader.ui.design.Tools123StripItem

/**
 * The whole-book translations this app has run, split into the ones that finished and the ones that
 * did not. A finished translation is a book ready to read; a book still being translated stays shut
 * so that a half-translated file cannot be mistaken for a whole one.
 */
@Composable
fun TaskListScreen(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
    vm: ShelfViewModel,
    history: com.tools123.epubreader.data.repo.TaskHistoryStore,
) {
    val state by vm.state.collectAsState()
    val powerBlocked by com.tools123.epubreader.data.offline.AiPriority.scheduler.powerBlocked.collectAsState()
    val recordedEntries by history.entries.collectAsState()
    val liveAttempts = state.bookTasks.values.filter { it.running || it.queued || it.foregroundPaused }.associateBy { it.attemptId }
    val historyEntries = recordedEntries.filterNot { it.kind == "lyrics" }.map { entry ->
        liveAttempts[entry.id]?.let { task ->
            entry.copy(done = task.done, total = task.total, status = "进行中", error = null)
        } ?: entry
    }
    var openResult by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<com.tools123.epubreader.data.repo.TaskHistoryEntry?>(null) }
    var historyFilter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(TaskHistoryFilter.ALL) }
    var historyError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val pdfTasks = remember(context) {
        com.tools123.epubreader.data.pdf.RemotePdfTasks.list(context).map {
            if (pdfHistoryFilter(it.state) == TaskHistoryFilter.ACTIVE) it.copy(state = "cancelled") else it
        }
    }
    var pdfDetail by remember { mutableStateOf<com.tools123.epubreader.data.pdf.RemotePdfTask?>(null) }
    val exportScope=rememberCoroutineScope()
    val conversions = com.tools123.epubreader.Tools123ReaderApp.instance.container.conversions
    var savingPdf by remember { mutableStateOf<PdfProgress?>(null) }
    var exportJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    savingPdf?.let { page ->
        com.tools123.epubreader.ui.tools.PdfOcrProgressDialog(page, null) { exportJob?.cancel() }
    }
    pdfDetail?.let { task ->
        val book=state.books.firstOrNull { it.filePath==task.file.absolutePath }
        AlertDialog(onDismissRequest = { pdfDetail = null }, title = { Text(book?.title ?: task.file.name) },
            text = { Text("PDF OCR · " + com.tools123.epubreader.ui.tools.remoteState(task.state) + " · ${task.done}/${task.total}") },
            dismissButton = { TextButton(onClick = { pdfDetail = null }) { Text(stringResource(R.string.action_close)) } },
            confirmButton = { if (book != null) TextButton(onClick = {
                pdfDetail = null
                savingPdf = PdfProgress()
                exportJob = exportScope.launch {
                    try {
                        val copy = conversions.chineseOcr(book, {}) { savingPdf = it }
                        conversions.linkOcrCopy(task.id, copy.id)
                        onOpenBook(copy.id)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { android.widget.Toast.makeText(context, e.localizedMessage, android.widget.Toast.LENGTH_LONG).show() }
                    finally { savingPdf = null }
                }
            }) { Text(stringResource(R.string.ocr_recreate_copy)) } })
    }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    // A book that has been deleted leaves its task behind, so the list follows the files on the shelf.
    val foreground by com.tools123.epubreader.data.offline.AiPriority.scheduler.foreground.collectAsState()
    val tasks = (ShelfFiles.liveTasks(state.bookTasks.values, state.books)).map {
        if (it.queued && foreground) it.copy(foregroundPaused = true) else it
    }
    fun removeTasks(ids: Set<String>) {
        vm.deleteTasks(ids)
    }
    fun pauseTask(task: BookTask) {
        vm.pauseTask(task.bookId)
    }
    val (activePdf, pastPdf) = pdfTasks.partition { pdfHistoryFilter(it.state) == TaskHistoryFilter.ACTIVE }
    val rows = tasks.filter { !it.complete && it.error == null }
        .sortedWith(compareByDescending<BookTask> { it.running }.thenBy { it.title.lowercase() })
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { selecting = false; selected = emptySet() }
    val pausable = rows.filter { it.running || it.queued || it.foregroundPaused }
    fun openPdfTask(task: RemotePdfTask) {
        exportScope.launch {
            val saved = conversions.savedOcr(task.id)
            if (saved != null) onOpenBook(saved.id) else pdfDetail = task
        }
    }

    Tools123Page(
        topBar = {
            Tools123BackBar(title = stringResource(R.string.settings_page_tasks), onBack = onBack)
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            Tools123Strip(
                items = listOf(
                    Tools123StripItem(uiText(com.tools123.epubreader.R.string.ui_active_tasks), rows.size + activePdf.size),
                    Tools123StripItem(uiText(com.tools123.epubreader.R.string.ui_task_history), historyEntries.size + pastPdf.size),
                ),
                selectedIndex = pager.currentPage,
                onSelect = { index -> scope.launch { pager.animateScrollToPage(index) } },
                equalWidth = true,
            )
            if (powerBlocked && pausable.isNotEmpty()) {
                androidx.compose.material3.Text("电量低已暂停", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.primary)
            }
            HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = androidx.compose.ui.Alignment.Top) { tab ->
            Column(Modifier.fillMaxSize()) {
            if (tab == 1) {
                val filters = TaskHistoryFilter.entries
                Tools123Strip(items = filters.map { Tools123StripItem(stringResource(it.label)) },
                    selectedIndex = filters.indexOf(historyFilter), onSelect = { historyFilter = filters[it] }, equalWidth = true)
                val filteredHistory = historyEntries.filter { historyFilter == TaskHistoryFilter.ALL || translationHistoryFilter(it.status) == historyFilter }
                val filteredPdf = pastPdf.filter { historyFilter == TaskHistoryFilter.ALL || pdfHistoryFilter(it.state) == historyFilter }
                var choosing by remember(historyFilter, pager.currentPage) { mutableStateOf(false) }
                var picked by remember(historyFilter, pager.currentPage) { mutableStateOf(emptySet<String>()) }
                val eligible = filteredHistory.map { it.id }.filterNot { it in liveAttempts }.toSet()
                val chosen = picked.intersect(eligible)
                fun toggle(id: String) {
                    if (id in eligible) picked = if (id in chosen) chosen - id else chosen + id
                }
                if (eligible.isNotEmpty() || choosing) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Tools123TextButton(if (choosing) stringResource(R.string.action_cancel) else stringResource(R.string.shelf_select_mode),
                            onClick = { choosing = !choosing; picked = emptySet() })
                        if (choosing) {
                            Tools123TextButton(stringResource(R.string.shelf_select_all), onClick = { picked = eligible })
                            Tools123TextButton("删除 (${chosen.size})", enabled = chosen.isNotEmpty(), onClick = {
                                runCatching { history.remove(chosen) }
                                    .onSuccess { choosing = false; picked = emptySet() }
                                    .onFailure { historyError = uiText(R.string.ui_could_not_delete_history) }
                            })
                        }
                    }
                }
                historyError?.let { androidx.compose.material3.Text(it, color = MaterialTheme.colorScheme.error) }
                if (filteredHistory.isEmpty() && filteredPdf.isEmpty()) Tools123EmptyState(icon = Tools123Icons.emptyBox, title = uiText(com.tools123.epubreader.R.string.ui_no_task_history_yet), modifier = Modifier.padding(top = 44.dp))
                var expanded by remember { mutableStateOf(emptySet<String>()) }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(filteredPdf, key = { "pdf:" + it.id }) { task ->
                        PdfTaskRow(task, state.books.firstOrNull { it.filePath == task.file.absolutePath }?.title) { openPdfTask(task) }
                    }
                    filteredHistory.groupBy { it.kind + ":" + it.sourceId }.forEach { (key, records) ->
                    val open = key in expanded
                    val groupIds = records.map { it.id }.filter { it in eligible }.toSet()
                    val allPicked = groupIds.isNotEmpty() && chosen.containsAll(groupIds)
                    fun expand() { expanded = if (open) expanded - key else expanded + key }
                    fun selectGroup() { picked = if (allPicked) chosen - groupIds else chosen + groupIds }
                    item(key = "group:$key") {
                        val source = records.first()
                        val format = state.books.firstOrNull { it.id == source.sourceId }?.documentFormat
                            ?: BookFormats.fromFileName(source.title)
                        Tools123Row(title = source.title, meta = "${records.size} 条翻译记录",
                            leading = { FileTypeIcon(format, Modifier.size(44.dp)) },
                            selection = if (choosing && groupIds.isNotEmpty()) allPicked to { _: Boolean -> selectGroup() } else null,
                            onClick = if (choosing) ({ selectGroup() }) else ({ expand() }),
                            actions = listOf(Tools123RowAction(if (open) Tools123Icons.chevronUp else Tools123Icons.chevronDown,
                                if (open) "收起记录" else "展开记录", ::expand)))
                    }
                    if (open) items(records, key = { it.id }) { entry ->
                        val status = if (powerBlocked && entry.id in liveAttempts) "电量低已暂停" else stringResource(translationHistoryFilter(entry.status).label)
                        val date = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
                        Tools123Row(title = if (entry.startedAt == 0L) "此前任务" else date.format(java.util.Date(entry.startedAt)),
                            meta = "全文翻译 · $status · ${entry.done}/${entry.total} · ${entry.language}\n${if (entry.startedAt == 0L) "此前任务（未记录时间）" else date.format(java.util.Date(entry.startedAt)) + " → " + if (entry.status == "进行中") status else date.format(java.util.Date(entry.finishedAt))}" + (entry.error?.let { "\n$it" } ?: ""),
                            selection = if (choosing && entry.id in eligible) (entry.id in chosen) to { _: Boolean -> toggle(entry.id) } else null,
                            onClick = when {
                                !choosing -> ({ openResult = entry.resultPath != null; detail = entry })
                                entry.id in eligible -> ({ toggle(entry.id) })
                                else -> null
                            },
                            metaMaxLines = 3,
                            trailing = { if (!choosing && entry.resultPath != null) Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_view_result), onClick = { openResult = true; detail = entry }) },
                            actions = if (choosing || entry.id in liveAttempts) emptyList() else listOf(Tools123RowAction(icon = Tools123Icons.trash, label = uiText(com.tools123.epubreader.R.string.ui_delete_history), onClick = {
                                runCatching { history.remove(setOf(entry.id)) }.onFailure { historyError = uiText(com.tools123.epubreader.R.string.ui_could_not_delete_history) }
                            })))
                    }
                    }
                }
            } else {
            if (rows.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Tools123TextButton(if (selecting) uiText(com.tools123.epubreader.R.string.action_cancel) else uiText(com.tools123.epubreader.R.string.shelf_select_mode), onClick = { selecting = !selecting; selected = emptySet() })
                    if (selecting) {
                        Tools123TextButton(uiText(com.tools123.epubreader.R.string.shelf_select_all), onClick = { selected = rows.map { it.bookId }.toSet() })
                        Tools123TextButton("删除 (${selected.count { id -> rows.any { it.bookId == id } }})", onClick = {
                            removeTasks(selected.intersect(rows.map { it.bookId }.toSet()))
                            selected = emptySet(); selecting = false
                        }, enabled = selected.isNotEmpty())
                    } else {
                        if (pausable.isNotEmpty()) Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_stop_all), onClick = { pausable.forEach { pauseTask(it) } })
                        Tools123TextButton("一键清除", onClick = { removeTasks(rows.map { it.bookId }.toSet()) })
                    }
                }
            }
            if (rows.isEmpty() && activePdf.isEmpty()) {
                Tools123EmptyState(
                    icon = Tools123Icons.emptyBox,
                    title = uiText(com.tools123.epubreader.R.string.ui_no_active_tasks),
                    modifier = Modifier.fillMaxWidth().padding(top = 44.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(activePdf, key = { "pdf:" + it.id }) { task ->
                        PdfTaskRow(task, state.books.firstOrNull { it.filePath == task.file.absolutePath }?.title) { openPdfTask(task) }
                    }
                    items(rows, key = { it.bookId }) { task ->
                        val book = state.books.firstOrNull { it.id == task.bookId }
                        TaskRow(
                            task = task,
                            book = book,
                            onOpen = if (selecting) {
                                { selected = if (task.bookId in selected) selected - task.bookId else selected + task.bookId }
                            } else {
                                null
                            },
                            onStop = { pauseTask(task) },
                            onResume = { vm.resumeTask(context, task.bookId) },
                            onDelete = { removeTasks(setOf(task.bookId)) },
                            selecting = selecting,
                            selected = task.bookId in selected,
                            onSelect = { selected = if (task.bookId in selected) selected - task.bookId else selected + task.bookId },
                        )
                    }
                }
            }
            }
        }
    }
        }
        }

    detail?.let { picked ->
        val entry = historyEntries.firstOrNull { it.id == picked.id } ?: picked
        val sourceExists = state.books.any { it.id == entry.sourceId && java.io.File(it.filePath).isFile }
        TaskHistoryDetail(entry, sourceExists, openResult = openResult, onDismiss = { detail = null }, onOpenSource = {
            onOpenBook(entry.sourceId)
        }, onRetry = {
            vm.startTranslateAll(context, entry.sourceId, entry.language)
            detail = null
        })
    }

    state.message?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeMessage,
            title = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeMessage,
        )
    }
}

internal enum class TaskHistoryFilter(val label: Int) {
    ALL(R.string.shelf_filter_all), ACTIVE(R.string.tasks_tab_running), COMPLETED(R.string.ui_completed),
    FAILED(R.string.ui_failed), STOPPED(R.string.ui_stopped)
}

internal fun pdfHistoryFilter(state: String) = when (state) {
    "upload", "queued", "running" -> TaskHistoryFilter.ACTIVE
    "done", "delivered" -> TaskHistoryFilter.COMPLETED
    "cancelled", "expired" -> TaskHistoryFilter.STOPPED
    else -> TaskHistoryFilter.FAILED
}

internal fun translationHistoryFilter(status: String) = when (status) {
    "进行中" -> TaskHistoryFilter.ACTIVE
    "已完成" -> TaskHistoryFilter.COMPLETED
    "失败" -> TaskHistoryFilter.FAILED
    else -> TaskHistoryFilter.STOPPED
}

@Composable
private fun PdfTaskRow(task: RemotePdfTask, title: String?, onClick: () -> Unit) {
    Tools123Row(
        title = title ?: task.file.name,
        meta = "PDF OCR · " + com.tools123.epubreader.ui.tools.remoteState(task.state) + " · ${task.done}/${task.total}",
        leading = { FileTypeIcon(BookFormat.PDF, Modifier.size(44.dp)) },
        onClick = onClick,
    )
}

@Composable
private fun TaskRow(
    task: BookTask,
    book: BookEntity?,
    onOpen: (() -> Unit)?,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    selecting: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Tools123Row(
        title = task.title.ifBlank { stringResource(R.string.tasks_book_missing) },
        meta = taskSubtitle(task, book),
        metaMaxLines = 3,
        leading = { FileTypeIcon(book?.documentFormat ?: BookFormats.fromFileName(task.title), Modifier.size(44.dp)) },
        selection = if (selecting) selected to { onSelect() } else null,
        onClick = onOpen,
        actions = if (selecting) emptyList() else buildList {
            if (!task.complete) add(Tools123RowAction(
                icon = if (task.running || task.queued || task.foregroundPaused) Tools123Icons.pause else Tools123Icons.play,
                label = if (task.running || task.queued || task.foregroundPaused) uiText(com.tools123.epubreader.R.string.action_pause) else if (task.error != null) uiText(com.tools123.epubreader.R.string.action_retry) else uiText(com.tools123.epubreader.R.string.action_continue),
                onClick = if (task.running || task.queued || task.foregroundPaused) onStop else onResume,
                tint = MaterialTheme.colorScheme.primary,
            ))
            add(Tools123RowAction(icon = Tools123Icons.trash, label = uiText(com.tools123.epubreader.R.string.glossary_delete), onClick = onDelete))
        },
        // The ring carries the progress number, so it sits at the edge where the eye lands on it.
        trailing = {
            if (!selecting && task.complete && onOpen != null) Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_view_result), onClick = onOpen)
            else if (!task.complete) TaskRingBadge(task = task, modifier = Modifier.padding(start = 4.dp))
        },
    )
}

@Composable
private fun taskSubtitle(task: BookTask, book: BookEntity?): String {
    val powerBlocked by com.tools123.epubreader.data.offline.AiPriority.scheduler.powerBlocked.collectAsState()
    val rate = task.speed?.collectAsState()?.value
    val runningLabel = if (task.kind == "book") {
        rate?.let { String.format(java.util.Locale.ROOT, "%.1f tok/s", it) } ?: "— tok/s"
    } else "进行中"
    val base = if (task.complete) {
        stringResource(R.string.shelf_task_done)
    } else {
        (when { powerBlocked && (task.running || task.queued || task.foregroundPaused) -> "电量低已暂停 · "; task.foregroundPaused -> "前台 AI 使用中，已暂停 · "; task.running -> "$runningLabel · ";
            task.queued -> uiText(com.tools123.epubreader.R.string.ui_waiting); task.error != null -> uiText(com.tools123.epubreader.R.string.ui_failed_3f4fef); else -> uiText(com.tools123.epubreader.R.string.ui_paused) }) + (task.stage?.takeIf { task.running } ?: "${task.done}/${task.total}")
    }
    val language = task.language.takeIf { it.isNotBlank() }
        ?: book?.language?.takeIf { it.isNotBlank() }
        ?: return base
    return "全文翻译 · $base · $language" +
        (task.error?.let { "\n$it" } ?: "")
}
