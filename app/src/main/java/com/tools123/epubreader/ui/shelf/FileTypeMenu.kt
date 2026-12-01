package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable2D
import androidx.compose.foundation.gestures.rememberDraggable2DState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.NewDocuments
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123MenuDivider
import com.tools123.epubreader.ui.design.Tools123MenuRow
import com.tools123.epubreader.ui.design.designMetrics
import kotlin.math.roundToInt

internal enum class FileCategory(val label: String, val filter: ShelfFilter, val format: BookFormat?) {
    PDF("PDF", ShelfFilter.PDF, BookFormat.PDF),
    DOC("DOC", ShelfFilter.WORD, BookFormat.DOCX),
    XLSX("XLSX", ShelfFilter.EXCEL, BookFormat.XLSX),
    PPT("PPT", ShelfFilter.PPT, BookFormat.PPTX),
    EPUB("EPUB", ShelfFilter.EPUB, BookFormat.EPUB),
    HTML("HTML", ShelfFilter.HTML, BookFormat.HTML),
    TXT("TXT", ShelfFilter.TXT, BookFormat.TXT)
}

/**
 * The Files page's + button: it opens a menu rather than the picker straight away, because there
 * are now two things to do there — create a blank document, or import one from the device.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileTypeMenu(enabled: Boolean, onImport: () -> Unit, onCreate: (BookFormat) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("file-menu", android.content.Context.MODE_PRIVATE) }
    var x by remember { mutableFloatStateOf(prefs.getFloat("x", 1f).coerceIn(0f, 1f)) }
    var y by remember { mutableFloatStateOf(prefs.getFloat("y", 1f).coerceIn(0f, 1f)) }
    var expanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxX = with(density) { (maxWidth - 56.dp).coerceAtLeast(0.dp).toPx() }
        val maxY = with(density) { (maxHeight - 56.dp).coerceAtLeast(0.dp).toPx() }
        val drag = rememberDraggable2DState { delta ->
            if (maxX > 0) x = (x + delta.x / maxX).coerceIn(0f, 1f)
            if (maxY > 0) y = (y + delta.y / maxY).coerceIn(0f, 1f)
            // Dragging is the gesture for moving the button, not for opening its menu.
            expanded = false
        }
        Box(Modifier.offset { IntOffset((x * maxX).roundToInt(), (y * maxY).roundToInt()) }.size(56.dp)) {
            FloatingActionButton(
                onClick = { if (enabled) expanded = true },
                modifier = Modifier.size(56.dp).draggable2D(drag, enabled = enabled,
                    onDragStopped = { prefs.edit().putFloat("x", x).putFloat("y", y).apply() }),
            ) { Icon(painterResource(Tools123Icons.add), uiText(com.tools123.epubreader.R.string.shelf_add)) }

            Tools123Menu(expanded = expanded, onDismiss = { expanded = false }, modifier = Modifier.width(224.dp)) {
                Text(
                    text = uiText(com.tools123.epubreader.R.string.ui_create),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
                )
                NewDocuments.CREATABLE.forEach { format ->
                    CreateDocumentRow(format) {
                        expanded = false
                        onCreate(format)
                    }
                }
                Tools123MenuDivider()
                Tools123MenuRow(Tools123Icons.importFile, uiText(com.tools123.epubreader.R.string.shelf_add_import)) {
                    expanded = false
                    onImport()
                }
            }
        }
    }
}

/**
 * One row of the create group. The file-type badge is the same one the file list draws, so PDF,
 * DOC, PPT and XLSX are told apart by their own colours rather than by four look-alike icons.
 */
@Composable
private fun CreateDocumentRow(format: BookFormat, onClick: () -> Unit) {
    val metrics = designMetrics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = metrics.gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTypeIcon(format, Modifier.size(metrics.icon))
        Spacer(Modifier.width(14.dp))
        Text(NewDocuments.label(format), style = MaterialTheme.typography.bodyLarge)
    }
}


@Composable
internal fun FileCategoryGrid(selected: FileCategory?, counts: Map<FileCategory, Int>, onSelect: (FileCategory) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FileCategory.entries.chunked(4).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                group.forEach { category ->
                    Surface(onClick = { onSelect(category) }, modifier = Modifier.weight(1f),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        color = if (selected == category) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (selected == category) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null) {
                        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FileTypeIcon(category.format, Modifier.size(28.dp))
                            Text("${category.label} ${counts[category] ?: 0}",
                                modifier = Modifier.padding(horizontal = 2.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelLarge, maxLines = 2)
                        }
                    }
                }
                repeat(4 - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

internal fun LibraryEntry.wasUsed(): Boolean = book?.let { it.lastOpenedAt > it.addedAt } ?: false
