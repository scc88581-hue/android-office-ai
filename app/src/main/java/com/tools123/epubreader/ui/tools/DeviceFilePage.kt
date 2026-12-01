package com.tools123.epubreader.ui.tools

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.DeviceFile
import com.tools123.epubreader.data.library.DeviceFileWalk
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Radio
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.shelf.FileTypeIcon
import java.text.DateFormat
import java.util.Date

@Composable
fun DeviceFilePage(
    job: ToolJob,
    files: List<DeviceFile>,
    loading: Boolean,
    needsAccess: Boolean,
    busy: Boolean,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onConfirm: (List<DeviceFile>) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(listOf<String>()) }
    LaunchedEffect(job) { onReload() }
    DisposableEffect(lifecycle, job) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onReload()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val visible = files.filter { DeviceFileWalk.matches(query, it.name, it.folder) }
    val multiple = job == ToolJob.MERGE
    val ready = !busy && if (multiple) chosen.size >= 2 else chosen.size == 1
    val m = designMetrics()
    Tools123Page(
        topBar = { Tools123BackBar(title = stringResource(titleFor(job)), onBack = onBack) },
        bottomBar = {
            Tools123CommandBar {
                Tools123Button(
                    label = if (multiple) {
                        stringResource(R.string.tools_pick_merge_action, chosen.size)
                    } else {
                        stringResource(R.string.tools_pick_convert)
                    },
                    onClick = {
                        val picked = chosen.mapNotNull { key -> files.firstOrNull { it.key == key } }
                        onConfirm(picked)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = ready,
                    icon = Tools123Icons.next,
                    height = 46.dp,
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = m.gutter),
        ) {
            Tools123Field(
                value = query,
                onValueChange = { query = it },
                label = stringResource(R.string.tools_pick_search),
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = Tools123Icons.search,
            )
            Text(
                stringResource(hintFor(job)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            )
            if (job == ToolJob.PDF_CHINESE_OCR) Text(stringResource(R.string.ocr_layout_hint),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
            if (needsAccess) {
                Tools123TextButton(
                    label = stringResource(R.string.tools_pick_grant),
                    onClick = { openAllFilesAccess(context) },
                    icon = Tools123Icons.key,
                )
            }
            if (job == ToolJob.PDF_WORD) {
                Text(
                    stringResource(R.string.editor_layout_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            when {
                loading && files.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        Tools123Spinner()
                    }
                }
                visible.isEmpty() -> {
                    Tools123EmptyState(
                        icon = Tools123Icons.emptyBox,
                        title = if (query.isBlank()) {
                            stringResource(R.string.tools_pick_empty)
                        } else {
                            stringResource(R.string.shelf_search_no_results)
                        },
                        hint = if (needsAccess && query.isBlank()) {
                            stringResource(R.string.tools_pick_need_access)
                        } else {
                            null
                        },
                    )
                }
                else -> {
                    LazyColumn(Modifier.weight(1f).padding(bottom = m.gapTight)) {
                        items(visible, key = { it.key }) { file ->
                            val index = chosen.indexOf(file.key)
                            val pick: () -> Unit = {
                                chosen = if (multiple) {
                                    if (index >= 0) chosen - file.key else chosen + file.key
                                } else {
                                    listOf(file.key)
                                }
                            }
                            Tools123Row(
                                title = file.name,
                                meta = fileDetail(file, if (multiple && index >= 0) index + 1 else 0),
                                // The same badge the shelf's file row draws, so the two file lists match.
                                leading = {
                                    FileTypeIcon(
                                        format = file.format,
                                        modifier = Modifier.size(44.dp),
                                    )
                                },
                                selection = if (multiple) (index >= 0) to { pick() } else null,
                                onClick = pick,
                                trailing = if (multiple) null else {
                                    { Tools123Radio(selected = index >= 0, onClick = pick) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fileDetail(file: DeviceFile, order: Int): String {
    val date = if (file.modifiedMillis > 0L) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.modifiedMillis))
    } else {
        ""
    }
    val parts = listOfNotNull(
        if (order > 0) "$order" else null,
        file.folder.ifBlank { null },
        DeviceFileWalk.formatBytes(file.size),
        date.ifBlank { null },
    )
    return parts.joinToString(" · ")
}

internal fun openAllFilesAccess(context: android.content.Context) {
    if (Environment.isExternalStorageManager()) return
    val specific = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    )
    val opened = runCatching { context.startActivity(specific) }.isSuccess
    if (!opened) {
        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }
}

private fun titleFor(job: ToolJob): Int = when (job) {
    ToolJob.MERGE -> R.string.tools_merge
    ToolJob.OFFICE -> R.string.tools_office_pdf
    ToolJob.PDF_EPUB -> R.string.tools_pdf_epub
    ToolJob.PDF_WORD -> R.string.tools_pdf_word
    ToolJob.PDF_IMAGES -> R.string.tools_pdf_images
    ToolJob.PDF_CHINESE_OCR -> R.string.tools_pdf_chinese_ocr
    ToolJob.CROP_MARGINS -> R.string.tools_crop_margins
    ToolJob.PDF_LONG -> R.string.tools_pdf_long
    ToolJob.ENCRYPT -> R.string.tools_pdf_encrypt
    ToolJob.DECRYPT -> R.string.tools_pdf_decrypt
    ToolJob.WATERMARK -> R.string.tools_pdf_watermark
    ToolJob.SIGN -> R.string.tools_pdf_sign
}

private fun hintFor(job: ToolJob): Int = when (job) {
    ToolJob.MERGE -> R.string.tools_pick_hint_merge
    ToolJob.OFFICE -> R.string.tools_pick_hint_office
    ToolJob.SIGN -> R.string.tools_pick_hint_sign
    else -> R.string.tools_pick_hint_one
}
