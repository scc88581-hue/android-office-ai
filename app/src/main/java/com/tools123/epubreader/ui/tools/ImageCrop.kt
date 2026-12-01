package com.tools123.epubreader.ui.tools

import com.tools123.epubreader.ui.i18n.uiText

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.tools123.epubreader.ui.design.Tools123Chip
import com.tools123.epubreader.ui.design.Tools123TextButton
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.tools123.epubreader.ui.design.designRadius
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123OutlineButton
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import java.io.ByteArrayOutputStream
import kotlin.math.min

internal data class CropFractions(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
)

@Composable
fun ImageCrop(
    bytes: ByteArray,
    onUse: (ByteArray) -> Unit,
    onCancel: () -> Unit,
) {
    val original = remember(bytes) { decodeForCrop(bytes) }
    var rotation by remember(bytes) { mutableStateOf(0) }
    val bitmap = remember(original, rotation) { original?.let { if (rotation == 0) it else rotateBitmap(it, rotation) } }
    var filter by remember(bytes) { mutableStateOf(CropFilter.COLOR) }
    var comparing by remember(bytes) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val effect = remember(filter) { cropColorMatrix(filter, 0f, if (filter == CropFilter.DOCUMENT) 1.6f else 1f) }
    var scale by remember(bytes) { mutableFloatStateOf(1f) }
    var pan by remember(bytes) { mutableStateOf(Offset.Zero) }
    var crop by remember(bytes) { mutableStateOf(CropFractions()) }
    var view by remember { mutableStateOf(IntSize.Zero) }
    val m = designMetrics()
    val context = LocalContext.current
    LaunchedEffect(bitmap, view) {
        bitmap?.let { crop = fittedCrop(view.width, view.height, it.width, it.height) }
        scale = 1f
        pan = Offset.Zero
    }
    Tools123Page(
        topBar = {
            Tools123TopBar(
                title = stringResource(R.string.tools_crop_title),
                leadingContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.arrowBack,
                        description = stringResource(R.string.action_back),
                        onClick = onCancel,
                    )
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = m.gutter), verticalAlignment = Alignment.CenterVertically) {
                    CropToolAction(icon = R.drawable.ic_as_rotate_left, label = uiText(com.tools123.epubreader.R.string.label_rotate_left), enabled = !saving, onClick = {
                        if (!saving) { rotation = (rotation + 270) % 360; scale = 1f; pan = Offset.Zero; crop = CropFractions() }
                    })
                    CropToolAction(icon = Tools123Icons.rotateRight, label = uiText(com.tools123.epubreader.R.string.label_rotate_right), enabled = !saving, onClick = {
                        if (!saving) { rotation = (rotation + 90) % 360; scale = 1f; pan = Offset.Zero; crop = CropFractions() }
                    })
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CropToolAction(icon = R.drawable.ic_as_auto_crop, label = uiText(com.tools123.epubreader.R.string.label_auto_crop), enabled = !saving, onClick = {
                            if (!saving) bitmap?.let { source ->
                                android.widget.Toast.makeText(context, uiText(com.tools123.epubreader.R.string.label_automatic_crop), android.widget.Toast.LENGTH_SHORT).show()
                                saving = true
                                scope.launch {
                                    try {
                                        val bounds = withContext(Dispatchers.Default) {
                                            val pixels = IntArray(source.width * source.height)
                                            source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
                                            adaptiveContentCrop(pixels, source.width, source.height)
                                        }
                                        val unchanged = bounds.contentEquals(intArrayOf(0, 0, source.width, source.height))
                                        android.widget.Toast.makeText(context,
                                            if (unchanged) uiText(com.tools123.epubreader.R.string.label_no_clear_edges_found_the_full_image_was_kept) else uiText(com.tools123.epubreader.R.string.label_automatic_crop_applied_drag_to_adjust),
                                            android.widget.Toast.LENGTH_SHORT).show()
                                        scale = 1f; pan = Offset.Zero
                                        crop = fittedCrop(view.width, view.height, source.width, source.height, bounds)
                                        error = null
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                                    } catch (_: Throwable) { error = uiText(com.tools123.epubreader.R.string.label_automatic_cropping_failed_adjust_the_crop_manually)
                                    } finally { saving = false }
                                }
                            }
                        })
                        CropFilter.entries.forEach { item ->
                            Tools123Chip(label = item.label, selected = filter == item, enabled = !saving, onClick = { filter = item })
                        }
                    }
                }
                error?.let { Text(it, modifier = Modifier.padding(horizontal = m.gutter),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            Tools123CommandBar(arrangement = Arrangement.spacedBy(m.gap)) {
                Tools123OutlineButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = onCancel,
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                    height = 46.dp,
                )
                Tools123Button(
                    label = if (saving) uiText(com.tools123.epubreader.R.string.label_processing) else uiText(com.tools123.epubreader.R.string.label_ok),
                    enabled = bitmap != null && !saving,
                    onClick = {
                        val source = bitmap
                        if (source == null || view.width <= 0 || view.height <= 0) {
                            error = uiText(com.tools123.epubreader.R.string.label_the_image_is_not_ready_yet_try_again_shortly)
                        } else {
                            val pixels = cropPixels(
                                view.width.toFloat(),
                                view.height.toFloat(),
                                source.width,
                                source.height,
                                scale,
                                pan.x,
                                pan.y,
                                crop,
                            )
                            val snapshot = runCatching { source.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                            if (snapshot == null) {
                                error = uiText(com.tools123.epubreader.R.string.label_image_processing_failed_retry_or_reset_the_image)
                            } else {
                                saving = true
                                val matrix = effect.copyOf()
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            cropJpeg(snapshot, pixels[0], pixels[1], pixels[2], pixels[3], matrix)
                                        }
                                        onUse(result)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        error = uiText(com.tools123.epubreader.R.string.label_image_processing_failed_retry_or_reset_the_image)
                                    } finally {
                                        if (!snapshot.isRecycled) snapshot.recycle()
                                        saving = false
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    height = 46.dp,
                )
                Tools123OutlineButton(label = uiText(com.tools123.epubreader.R.string.label_reset), enabled = !saving, modifier = Modifier.weight(1f), height = 46.dp,
                    onClick = {
                        rotation = 0; filter = CropFilter.COLOR; scale = 1f; pan = Offset.Zero
                        crop = bitmap?.let { fittedCrop(view.width, view.height, it.width, it.height) } ?: CropFractions(); comparing = false; error = null
                    })
                Box(Modifier.weight(1f).height(48.dp)
                    .background(if (comparing) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, designRadius().card)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, designRadius().card)
                    .semantics { contentDescription = uiText(com.tools123.epubreader.R.string.label_hold_to_view_the_original_release_to_restore_the_filter) }
                    .pointerInput(bytes, saving) {
                        if (!saving) detectTapGestures(onPress = {
                            comparing = true
                            try { tryAwaitRelease() } finally { comparing = false }
                        })
                    }, contentAlignment = Alignment.Center) {
                    Text(uiText(com.tools123.epubreader.R.string.label_compare), color = if (saving) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                }
            }
            }
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(24.dp)
                .onSizeChanged { view = it }
                .pointerInput(view) {
                    val width = view.width.toFloat().coerceAtLeast(1f)
                    val height = view.height.toFloat().coerceAtLeast(1f)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        var mode = cropDrag(start, width, height, crop)
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val zoom = event.calculateZoom()
                                val drag = event.calculatePan()
                                if (zoom != 1f) scale = (scale * zoom).coerceIn(1f, 6f)
                                pan += drag
                                mode = "image"
                            } else if (pressed.size == 1) {
                                val drag = pressed[0].position - pressed[0].previousPosition
                                when (mode) {
                                    "move" -> crop = moveCrop(crop, drag.x / width, drag.y / height)
                                    "left" -> crop = crop.copy(left = (crop.left + drag.x / width).coerceIn(0f, crop.right - min(0.08f, (crop.right - crop.left) / 2f)))
                                    "right" -> crop = crop.copy(right = (crop.right + drag.x / width).coerceIn(crop.left + min(0.08f, (crop.right - crop.left) / 2f), 1f))
                                    "top" -> crop = crop.copy(top = (crop.top + drag.y / height).coerceIn(0f, crop.bottom - min(0.08f, (crop.bottom - crop.top) / 2f)))
                                    "bottom" -> crop = crop.copy(bottom = (crop.bottom + drag.y / height).coerceIn(crop.top + min(0.08f, (crop.bottom - crop.top) / 2f), 1f))
                                    else -> pan += drag
                                }
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val source = bitmap
            if (source != null) {
                val handleColor = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxSize()) {
                    val image = source.asImageBitmap()
                    val fit = min(size.width / source.width, size.height / source.height) * scale
                    val dw = source.width * fit
                    val dh = source.height * fit
                    val ox = (size.width - dw) / 2f + pan.x
                    val oy = (size.height - dh) / 2f + pan.y
                    drawImage(
                        image,
                        dstOffset = IntOffset(ox.toInt(), oy.toInt()),
                        dstSize = IntSize(dw.toInt().coerceAtLeast(1), dh.toInt().coerceAtLeast(1)),
                        colorFilter = if (comparing) null else ColorFilter.colorMatrix(ColorMatrix(effect)),
                    )
                    val cropLeft = crop.left * size.width
                    val cropTop = crop.top * size.height
                    val cropWidth = (crop.right - crop.left) * size.width
                    val cropHeight = (crop.bottom - crop.top) * size.height
                    val shade = Color.Black.copy(alpha = 0.45f)
                    drawRect(shade, size = Size(size.width, cropTop))
                    drawRect(shade, topLeft = Offset(0f, cropTop), size = Size(cropLeft, cropHeight))
                    drawRect(shade, topLeft = Offset(cropLeft + cropWidth, cropTop), size = Size((size.width - cropLeft - cropWidth).coerceAtLeast(0f), cropHeight))
                    drawRect(shade, topLeft = Offset(0f, cropTop + cropHeight), size = Size(size.width, (size.height - cropTop - cropHeight).coerceAtLeast(0f)))
                    drawRect(Color.White, topLeft = Offset(cropLeft, cropTop), size = Size(cropWidth, cropHeight), style = Stroke(3f))
                    val handles = listOf(
                        Offset(cropLeft, cropTop),
                        Offset(cropLeft + cropWidth, cropTop),
                        Offset(cropLeft, cropTop + cropHeight),
                        Offset(cropLeft + cropWidth, cropTop + cropHeight),
                    )
                    handles.forEach { point ->
                        drawCircle(Color.White, radius = 14f, center = point)
                        drawCircle(handleColor, radius = 8f, center = point)
                    }
                }
            }
        }
    }
}

private fun cropDrag(point: Offset, width: Float, height: Float, crop: CropFractions): String {
    val left = crop.left * width
    val right = crop.right * width
    val top = crop.top * height
    val bottom = crop.bottom * height
    val reach = 48f
    val nearLeft = kotlin.math.abs(point.x - left) <= reach
    val nearRight = kotlin.math.abs(point.x - right) <= reach
    val nearTop = kotlin.math.abs(point.y - top) <= reach
    val nearBottom = kotlin.math.abs(point.y - bottom) <= reach
    return when {
        nearLeft && (nearTop || nearBottom || point.y in top..bottom) -> "left"
        nearRight && (nearTop || nearBottom || point.y in top..bottom) -> "right"
        nearTop -> "top"
        nearBottom -> "bottom"
        point.x in left..right && point.y in top..bottom -> "move"
        else -> "image"
    }
}

private fun moveCrop(crop: CropFractions, dx: Float, dy: Float): CropFractions {
    val width = crop.right - crop.left
    val height = crop.bottom - crop.top
    val left = (crop.left + dx).coerceIn(0f, 1f - width)
    val top = (crop.top + dy).coerceIn(0f, 1f - height)
    return CropFractions(left, top, left + width, top + height)
}

internal fun cropPixels(
    viewW: Float,
    viewH: Float,
    bitmapW: Int,
    bitmapH: Int,
    scale: Float,
    panX: Float,
    panY: Float,
    crop: CropFractions,
): IntArray {
    if (viewW <= 0f || viewH <= 0f || bitmapW <= 0 || bitmapH <= 0) {
        return intArrayOf(0, 0, bitmapW.coerceAtLeast(1), bitmapH.coerceAtLeast(1))
    }
    val fit = min(viewW / bitmapW, viewH / bitmapH)
    val draw = fit * scale.coerceAtLeast(0.2f)
    val ox = (viewW - bitmapW * draw) / 2f + panX
    val oy = (viewH - bitmapH * draw) / 2f + panY
    fun mapX(fraction: Float) = ((fraction * viewW) - ox) / draw
    fun mapY(fraction: Float) = ((fraction * viewH) - oy) / draw
    val x0 = mapX(crop.left).coerceIn(0f, (bitmapW - 1).toFloat())
    val y0 = mapY(crop.top).coerceIn(0f, (bitmapH - 1).toFloat())
    val x1 = mapX(crop.right).coerceIn(x0 + 1f, bitmapW.toFloat())
    val y1 = mapY(crop.bottom).coerceIn(y0 + 1f, bitmapH.toFloat())
    return intArrayOf(x0.toInt(), y0.toInt(), (x1 - x0).toInt().coerceAtLeast(1), (y1 - y0).toInt().coerceAtLeast(1))
}

internal fun decodeForCrop(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (longest / sample > 2400) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

internal fun rotateBitmap(bitmap: Bitmap, degrees: Int): Bitmap {
    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

internal fun cropJpeg(bitmap: Bitmap, x: Int, y: Int, width: Int, height: Int, effect: FloatArray? = null): ByteArray {
    val left = x.coerceIn(0, bitmap.width - 1)
    val top = y.coerceIn(0, bitmap.height - 1)
    val cropped = Bitmap.createBitmap(
        bitmap,
        left,
        top,
        min(width.coerceAtLeast(1), bitmap.width - left),
        min(height.coerceAtLeast(1), bitmap.height - top),
    )
    val rendered = if (effect != null) Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888).also {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(effect)
        }
        android.graphics.Canvas(it).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(cropped, 0f, 0f, paint)
        }
    } else cropped
    try {
        val output = ByteArrayOutputStream()
        check(rendered.compress(Bitmap.CompressFormat.JPEG, 95, output))
        return output.toByteArray()
    } finally {
        if (rendered !== cropped) rendered.recycle()
        if (cropped !== bitmap) cropped.recycle()
    }
}

@Composable
private fun CropToolAction(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(Modifier.width(56.dp).height(64.dp).clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else .4f)
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}
