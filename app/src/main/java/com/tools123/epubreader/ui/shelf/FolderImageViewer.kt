package com.tools123.epubreader.ui.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.tools123.epubreader.ui.design.Tools123Icons
import java.io.File

@Composable
internal fun FolderImageViewer(file: File, onClose: () -> Unit) {
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var translation by remember(file) { mutableStateOf(Offset.Zero) }
    var aspect by remember(file) { mutableFloatStateOf(0f) }
    var failed by remember(file) { mutableStateOf(false) }

    fun transform(focus: Offset, pan: Offset, factor: Float, width: Int, height: Int) {
        if (aspect <= 0f) return
        val next = (scale * factor).coerceIn(1f, 8f)
        val center = Offset(width / 2f, height / 2f)
        val offset = (translation - (focus - center)) * (next / scale) + (focus - center) + pan
        val maxX = ((minOf(width.toFloat(), height * aspect) * next - width) / 2).coerceAtLeast(0f)
        val maxY = ((minOf(height.toFloat(), width / aspect) * next - height) / 2).coerceAtLeast(0f)
        translation = Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
        scale = next
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF111111))) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(Tools123Icons.chevronLeft), "返回文件夹", tint = Color.White)
                }
                Text(file.name, Modifier.weight(1f).padding(end = 16.dp), color = Color.White,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()
                .pointerInput(file) { detectTransformGestures { focus, pan, zoom, _ ->
                    transform(focus, pan, zoom, size.width, size.height)
                } }
                .pointerInput(file) { detectTapGestures(onDoubleTap = {
                    transform(it, Offset.Zero, if (scale > 1f) 1f / scale else 2f, size.width, size.height)
                }) }, contentAlignment = Alignment.Center) {
                AsyncImage(model = file, contentDescription = file.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = translation.x
                        translationY = translation.y
                    },
                    onSuccess = { state ->
                        val image = state.result.drawable
                        if (image.intrinsicHeight > 0) aspect = image.intrinsicWidth.toFloat() / image.intrinsicHeight
                    },
                    onError = { failed = true })
                if (failed) Text("无法读取这张图片", color = Color.White)
                else if (aspect == 0f) CircularProgressIndicator()
            }
        }
    }
}
