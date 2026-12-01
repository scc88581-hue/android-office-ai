package com.tools123.epubreader.ui.sign

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.DeviceFile
import com.tools123.epubreader.data.pdf.PdfStamp
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123OutlineButton
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import kotlin.math.roundToInt

/**
 * The page the signed document is placed on: the PDF's pages in a column, the signatures sitting on top of
 * them, and the two actions the reader asked for at the bottom, adding one on the left and saving on the
 * right. Saving stays disabled while there is nothing to save.
 */
@Composable
fun PdfSignPage(
    item: DeviceFile,
    vm: PdfSignViewModel,
    busy: Boolean,
    onSave: (List<PdfStamp.Mark>) -> Unit,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsState()
    val listState = rememberLazyListState()
    var showPad by remember { mutableStateOf(false) }
    var listWidth by remember { mutableStateOf(0) }

    BackHandler(onBack = { if (showPad) showPad = false else onBack() })
    LaunchedEffect(item.key) { vm.load(item) }
    DisposableEffect(item.key) { onDispose { vm.release() } }

    if (showPad) {
        SignaturePadPage(
            onCancel = { showPad = false },
            onConfirm = { ink ->
                showPad = false
                vm.addMark(ink)
            },
        )
        return
    }

    LaunchedEffect(listState, state.pageCount, listWidth) {
        snapshotFlow {
            val shown = listState.layoutInfo.visibleItemsInfo
            Pair(shown.firstOrNull()?.index ?: -1, shown.lastOrNull()?.index ?: -1)
        }.collect { (first, last) ->
            if (first >= 0 && last >= first) vm.setVisible(first, last, listWidth)
        }
    }

    val m = designMetrics()
    Tools123Page(
        topBar = {
            Tools123TopBar(
                title = item.name,
                leadingContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.arrowBack,
                        description = stringResource(R.string.action_back),
                        onClick = onBack,
                    )
                },
                actionContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.undo,
                        description = stringResource(R.string.tools_sign_undo),
                        onClick = vm::undoMark,
                        enabled = state.marks.isNotEmpty(),
                    )
                },
            )
        },
        bottomBar = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .navigationBarsPadding()
                    .padding(horizontal = m.gutter, vertical = m.gapTight),
                verticalArrangement = Arrangement.spacedBy(m.gapTight),
            ) {
                Tools123Divider()
                Text(
                    stringResource(R.string.tools_sign_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (busy) {
                    Tools123ProgressBar(progress = null, modifier = Modifier.fillMaxWidth(), height = 3.dp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(m.gap)) {
                    Tools123OutlineButton(
                        label = stringResource(R.string.tools_sign_add),
                        onClick = { showPad = true },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        icon = Tools123Icons.penFill,
                        height = 46.dp,
                    )
                    Tools123Button(
                        label = stringResource(R.string.action_save),
                        onClick = { onSave(vm.pdfMarks()) },
                        enabled = state.marks.isNotEmpty() && !busy,
                        modifier = Modifier.weight(1f),
                        icon = Tools123Icons.download,
                        height = 46.dp,
                    )
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            val blocked = state.blocked
            when {
                blocked != null -> Tools123EmptyState(
                    icon = Tools123Icons.alert,
                    title = stringResource(
                        if (blocked == SignBlocked.LOCKED) R.string.tools_sign_locked
                        else R.string.tools_sign_unreadable,
                    ),
                    modifier = Modifier.fillMaxSize(),
                )
                state.loading || state.pageCount == 0 -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { Tools123Spinner() }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { listWidth = it.width },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
                ) {
                    items(count = state.pageCount, key = { index -> index }) { index ->
                        SignPageCell(
                            index = index,
                            state = state,
                            onSelect = vm::selectMark,
                            onTransform = vm::transformMark,
                            onRemove = vm::removeMark,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SignPageCell(
    index: Int,
    state: SignUiState,
    onSelect: (Int) -> Unit,
    onTransform: (Int, Float, Float, Float) -> Unit,
    onRemove: (Int) -> Unit,
) {
    val marksNow = rememberUpdatedState(state.marks)
    val page = state.pages[index]
    // The document answers height over width; Compose's aspect ratio wants it the other way round.
    val ratio = (state.aspects[index] ?: 1.35f)
    val pageMarks = state.marks.filter { it.page == index }
    var box by remember { mutableStateOf(IntSize.Zero) }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .aspectRatio(1f / ratio)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .onSizeChanged { box = it }
            .pointerInput(index) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val height = size.height.toFloat().coerceAtLeast(1f)
                    val hit = marksNow.value
                        .filter { it.page == index }
                        .lastOrNull { covers(it, down.position, width, height) }
                    // A touch that is not on a signature belongs to the list, which scrolls.
                    if (hit == null) return@awaitEachGesture
                    onSelect(hit.id)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            val drag = event.calculatePan()
                            onTransform(hit.id, drag.x / width, drag.y / height, event.calculateZoom())
                        } else {
                            val change = pressed.first()
                            val drag = change.position - change.previousPosition
                            if (drag != Offset.Zero) {
                                onTransform(hit.id, drag.x / width, drag.y / height, 1f)
                            }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        if (page != null) {
            Image(
                bitmap = page.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
            )
        }
        val accent = MaterialTheme.colorScheme.primary
        val selected = pageMarks.firstOrNull { it.id == state.selected }
        Canvas(Modifier.fillMaxSize()) {
            pageMarks.forEach { mark ->
                drawImage(
                    image = mark.ink.asImageBitmap(),
                    dstOffset = IntOffset(
                        (mark.left * size.width).roundToInt(),
                        (mark.top * size.height).roundToInt(),
                    ),
                    dstSize = IntSize(
                        (mark.width * size.width).roundToInt().coerceAtLeast(1),
                        (mark.height * size.height).roundToInt().coerceAtLeast(1),
                    ),
                )
            }
            selected?.let { mark ->
                val boxLeft = mark.left * size.width
                val boxTop = mark.top * size.height
                val boxWidth = mark.width * size.width
                val boxHeight = mark.height * size.height
                drawRect(
                    color = accent,
                    topLeft = Offset(boxLeft, boxTop),
                    size = Size(boxWidth, boxHeight),
                    style = Stroke(width = 2.dp.toPx()),
                )
                // The corners say the frame belongs to the signature and not to the page.
                val tick = 7.dp.toPx()
                listOf(
                    Offset(boxLeft, boxTop),
                    Offset(boxLeft + boxWidth, boxTop),
                    Offset(boxLeft, boxTop + boxHeight),
                    Offset(boxLeft + boxWidth, boxTop + boxHeight),
                ).forEach { corner ->
                    drawRect(accent, topLeft = corner - Offset(tick / 2f, tick / 2f), size = Size(tick, tick))
                }
            }
        }
        if (selected != null && box.width > 0 && box.height > 0) {
            val reach = 44.dp
            val buttonPx = with(androidx.compose.ui.platform.LocalDensity.current) { reach.roundToPx() }
            val left = ((selected.left + selected.width) * box.width - buttonPx)
                .coerceAtLeast(0f)
                .roundToInt()
            val top = (selected.top * box.height)
                .coerceAtMost((box.height - buttonPx).coerceAtLeast(0).toFloat())
                .roundToInt()
            Tools123IconAction(
                icon = Tools123Icons.close,
                description = stringResource(R.string.tools_sign_delete),
                onClick = { onRemove(selected.id) },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(left, top) }
                    .size(reach),
                size = reach,
                iconSize = designMetrics().icon,
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Whether a touch landed on the rectangle a signature occupies. */
private fun covers(mark: SignMark, point: Offset, width: Float, height: Float): Boolean {
    val left = mark.left * width
    val top = mark.top * height
    return point.x >= left && point.x <= left + mark.width * width &&
        point.y >= top && point.y <= top + mark.height * height
}
