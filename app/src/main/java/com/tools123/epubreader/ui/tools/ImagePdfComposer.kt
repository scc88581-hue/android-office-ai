package com.tools123.epubreader.ui.tools

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import com.tools123.epubreader.R
import com.tools123.epubreader.data.pdf.ImagePdfOrder
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics

@Composable
fun ImagePdfComposer(
    pages: List<ImagePdfPage>,
    suggestedName: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (pages: List<ImagePdfPage>, name: String, directory: Uri) -> Unit,
) {
    val context = LocalContext.current
    var ordered by remember(pages) { mutableStateOf(pages) }
    var name by remember(suggestedName) { mutableStateOf(suggestedName) }
    var directory by remember { mutableStateOf<Uri?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        directory = uri
        folder = DocumentFile.fromTreeUri(context, uri)?.name
            ?: uri.lastPathSegment?.substringAfter(':')?.substringAfterLast('/')
    }
    val ready = !busy && directory != null && ImagePdfOrder.baseName(name) != null && ordered.isNotEmpty()
    val m = designMetrics()
    Tools123Page(
        topBar = {
            Tools123TopBar(
                title = stringResource(R.string.tools_image_pdf_title),
                leadingContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.arrowBack,
                        description = stringResource(R.string.action_back),
                        onClick = onDismiss,
                        enabled = !busy,
                    )
                },
            )
        },
        bottomBar = {
            Tools123CommandBar {
                Tools123Button(
                    label = stringResource(R.string.tools_image_pdf_make),
                    onClick = {
                        val base = ImagePdfOrder.baseName(name) ?: return@Tools123Button
                        val chosen = directory ?: return@Tools123Button
                        onConfirm(ordered, base, chosen)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = ready,
                    icon = Tools123Icons.doc,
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
            Text(
                stringResource(R.string.tools_image_pdf_order),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Tools123Field(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.tools_image_pdf_name),
                modifier = Modifier.fillMaxWidth().padding(top = m.gap),
                leadingIcon = Tools123Icons.doc,
            )
            Tools123TextButton(
                label = folder ?: stringResource(R.string.tools_image_pdf_pick_folder),
                onClick = { pickFolder.launch(null) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                icon = Tools123Icons.folderOpen,
            )
            ReorderRows(
                ordered = ordered,
                busy = busy,
                onChange = { ordered = it },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = m.gapTight, bottom = m.gapTight),
            )
        }
    }
}

@Composable
private fun ReorderRows(
    ordered: List<ImagePdfPage>,
    busy: Boolean,
    onChange: (List<ImagePdfPage>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val span = with(LocalDensity.current) { 76.dp.toPx() }
    val target = if (dragFrom >= 0) ImagePdfOrder.dropIndex(dragFrom, ordered.size, dragOffset, span) else -1
    LazyColumn(state = listState, modifier = modifier) {
        itemsIndexed(ordered, key = { index, page -> pageKey(page, index) }) { index, page ->
            val shift = when {
                dragFrom < 0 || index == dragFrom -> 0f
                dragFrom < target && index in (dragFrom + 1)..target -> -span
                target < dragFrom && index in target until dragFrom -> span
                else -> 0f
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .zIndex(if (index == dragFrom) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (index == dragFrom) dragOffset else shift
                        shadowElevation = if (index == dragFrom) 12f else 0f
                    }
                    .background(
                        if (index == dragFrom) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surfaceContainer,
                    )
                    .pointerInput(index, busy, ordered.size) {
                        if (busy) return@pointerInput
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragFrom = index
                                dragOffset = 0f
                            },
                            onDragEnd = {
                                val from = dragFrom
                                val to = ImagePdfOrder.dropIndex(from, ordered.size, dragOffset, span)
                                dragFrom = -1
                                dragOffset = 0f
                                if (from >= 0 && from != to) onChange(ImagePdfOrder.relocate(ordered, from, to))
                            },
                            onDragCancel = {
                                dragFrom = -1
                                dragOffset = 0f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                            },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${index + 1}",
                    modifier = Modifier.padding(start = 4.dp).size(width = 28.dp, height = 24.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                AsyncImage(
                    model = when (page) {
                        is ImagePdfPage.Content -> page.uri
                        is ImagePdfPage.Local -> page.file
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp),
                )
                Box(Modifier.weight(1f))
                Icon(
                    painter = painterResource(Tools123Icons.drag),
                    contentDescription = stringResource(R.string.tools_image_pdf_order),
                    modifier = Modifier.padding(end = 8.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun pageKey(page: ImagePdfPage, index: Int): String = when (page) {
    is ImagePdfPage.Content -> page.uri.toString()
    is ImagePdfPage.Local -> page.file.absolutePath
}.ifBlank { "page-$index" } + "#$index"
