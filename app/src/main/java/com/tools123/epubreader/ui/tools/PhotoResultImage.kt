package com.tools123.epubreader.ui.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.data.offline.OcrBox

internal fun selectedOrAll(value: TextFieldValue): String =
    if (value.selection.collapsed) value.text
    else value.text.substring(value.selection.min, value.selection.max)

@Composable
internal fun SelectablePhotoText(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit) {
    // Read-only text fields expose native selection handles and retain the range for our copy button.
    BasicTextField(value = value, onValueChange = onValueChange, readOnly = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp))
}

@Composable
internal fun OcrProofOverlay(image: ImageBitmap, boxes: List<OcrBox>) {
    Canvas(Modifier.fillMaxSize()) {
        val fit = minOf(size.width / image.width, size.height / image.height)
        val w = image.width * fit
        val h = image.height * fit
        val x = (size.width - w) / 2
        val y = (size.height - h) / 2
        val color = Color(0xFF00E5A0)
        boxes.forEach { box ->
            val left = x + box.left * w
            val top = y + box.top * h
            val width = (box.right - box.left) * w
            val height = (box.bottom - box.top) * h
            if (width > 0 && height > 0) {
                drawRect(color.copy(alpha = .08f), Offset(left, top), Size(width, height))
                drawRect(color, Offset(left, top), Size(width, height), style = Stroke(1.dp.toPx()))
                val corner = minOf(8.dp.toPx(), width / 3, height / 3)
                for (right in listOf(false, true)) for (bottom in listOf(false, true)) {
                    val anchor = Offset(if (right) left + width else left, if (bottom) top + height else top)
                    drawLine(color, anchor, anchor + Offset(if (right) -corner else corner, 0f), 2.dp.toPx())
                    drawLine(color, anchor, anchor + Offset(0f, if (bottom) -corner else corner), 2.dp.toPx())
                }
            }
        }
    }
}

@Composable
internal fun PhotoImageViewer(image: ImageBitmap, boxes: List<OcrBox> = emptyList()) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        var zoom by remember(image, width, height) { mutableFloatStateOf(1f) }
        var pan by remember(image, width, height) { mutableStateOf(Offset.Zero) }
        val fit = minOf(width / image.width, height / image.height)
        val transform = rememberTransformableState { factor, movement, _ ->
            val next = (zoom * factor).coerceIn(1f, 6f)
            val shifted = pan * (next / zoom) + movement
            val limitX = ((image.width * fit * next - width) / 2).coerceAtLeast(0f)
            val limitY = ((image.height * fit * next - height) / 2).coerceAtLeast(0f)
            pan = Offset(shifted.x.coerceIn(-limitX, limitX), shifted.y.coerceIn(-limitY, limitY))
            zoom = next
        }
        // One transform for both layers keeps every OCR rectangle attached to its source pixels.
        // At 1x, a single finger remains available to scroll the surrounding results page.
        Box(Modifier.fillMaxSize().transformable(transform, canPan = { zoom > 1f })) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
            }) {
                Image(image, contentDescription = "图片，支持双指缩放",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                if (boxes.isNotEmpty()) OcrProofOverlay(image, boxes)
            }
        }
    }
}
