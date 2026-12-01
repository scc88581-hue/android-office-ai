package com.tools123.epubreader.ui.shot

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import android.graphics.Bitmap
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tools123.epubreader.R
import com.tools123.epubreader.ui.design.Tools123ActionRow
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123MenuDivider
import com.tools123.epubreader.ui.design.Tools123Sheet
import com.tools123.epubreader.ui.design.Tools123SheetHeader
import com.tools123.epubreader.ui.reader.findReaderActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/**
 * A free screenshot any reader can offer: the menu arms it, a drag picks the area, and the sheet
 * under the picker saves, shares or copies what was picked.
 *
 * The capture is the window's own pixels ([PixelCopy]), so it takes what every reader draws - the
 * WebView pages of epub/txt/html as well as the canvas the craft engines paint - not just the
 * Compose layers around them.
 */
object FreeShot {
    internal var active by mutableStateOf(false)
        private set

    /** Arms the picker: the next drag on the page chooses the area. */
    fun start() {
        active = true
    }

    internal fun stop() {
        active = false
    }
}

/** The picker and its result sheet; mounted once, at the root of the app. */
@Composable
fun FreeShotHost() {
    if (!FreeShot.active) return
    val context = LocalContext.current
    val activity = remember(context) { context.findReaderActivity() }
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<ShotPhase>(ShotPhase.Picking) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var start by remember { mutableStateOf<Offset?>(null) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var busy by remember { mutableStateOf(false) }

    BackHandler(enabled = phase !is ShotPhase.Ready) { FreeShot.stop() }

    LaunchedEffect(phase) {
        val capturing = phase as? ShotPhase.Capturing ?: return@LaunchedEffect
        if (activity == null) {
            Toast.makeText(context, R.string.shot_failed, Toast.LENGTH_SHORT).show()
            FreeShot.stop()
            return@LaunchedEffect
        }
        // The picker has to be gone from the screen before the window is copied: two frames let
        // the scrim leave and the page under it be drawn again.
        withFrameNanos { }
        withFrameNanos { }
        val area = capturing.area.translate(origin)
        val shot = grabWindow(activity, area)
        if (shot == null) {
            Toast.makeText(context, R.string.shot_failed, Toast.LENGTH_SHORT).show()
            FreeShot.stop()
        } else {
            phase = ShotPhase.Ready(shot)
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        if (phase == ShotPhase.Picking) {
            val area = pickArea(start, finger)
            Canvas(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        start = down.position
                        finger = down.position
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            finger = change.position
                            change.consume()
                        }
                        val picked = pickArea(start, finger)
                        val drag = (finger ?: Offset.Zero) - (start ?: Offset.Zero)
                        if (picked != null && drag.getDistance() > 16.dp.toPx() &&
                            picked.width > 24.dp.toPx() && picked.height > 24.dp.toPx()
                        ) {
                            phase = ShotPhase.Capturing(picked)
                        } else {
                            // A tap (or a speck) is a cancel, not a one-pixel picture.
                            FreeShot.stop()
                        }
                    }
                },
            ) {
                val dim = Color(0x8C000000)
                if (area == null) {
                    drawRect(dim)
                } else {
                    // The hole is drawn as the four bands around it, so the picked area keeps the
                    // page's own colours and only the rest is dimmed.
                    drawRect(dim, size = Size(size.width, area.top))
                    drawRect(dim, topLeft = Offset(0f, area.bottom), size = Size(size.width, size.height - area.bottom))
                    drawRect(dim, topLeft = Offset(0f, area.top), size = Size(area.left, area.height))
                    drawRect(dim, topLeft = Offset(area.right, area.top), size = Size(size.width - area.right, area.height))
                    drawRect(Color.White, topLeft = area.topLeft, size = area.size, style = Stroke(width = 1.5.dp.toPx()))
                    val handle = 3.dp.toPx()
                    for (corner in listOf(area.topLeft, Offset(area.right, area.top), area.bottomLeft, area.bottomRight)) {
                        drawCircle(Color.White, radius = handle, center = corner)
                    }
                }
            }
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp, start = 24.dp, end = 24.dp),
                shape = RoundedCornerShape(50),
                color = Color(0xCC000000),
                contentColor = Color.White,
            ) {
                Text(
                    text = stringResource(R.string.shot_hint),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

    val ready = phase as? ShotPhase.Ready ?: return
    val shot = ready.bitmap
    Tools123Sheet(onDismiss = { FreeShot.stop() }) {
        Tools123SheetHeader(
            title = stringResource(R.string.shot_free),
            subtitle = stringResource(R.string.shot_size, shot.width, shot.height),
            leading = {
                Image(
                    bitmap = shot.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop,
                )
            },
        )
        Tools123MenuDivider()
        Tools123ActionRow(
            icon = Tools123Icons.download,
            label = stringResource(R.string.shot_save_gallery),
            enabled = !busy,
        ) {
            busy = true
            scope.launch {
                val saved = withContext(Dispatchers.IO) { saveToGallery(context, shot) }
                busy = false
                Toast.makeText(context, if (saved) R.string.shot_saved else R.string.shot_failed, Toast.LENGTH_SHORT).show()
                if (saved) FreeShot.stop()
            }
        }
        Tools123ActionRow(
            icon = Tools123Icons.share,
            label = stringResource(R.string.shot_share),
            enabled = !busy,
        ) {
            busy = true
            scope.launch {
                val uri = withContext(Dispatchers.IO) { shotUri(context, shot) }
                busy = false
                if (uri == null) {
                    Toast.makeText(context, R.string.shot_failed, Toast.LENGTH_SHORT).show()
                } else {
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try {
                        context.startActivity(Intent.createChooser(send, context.getString(R.string.shot_share)))
                        FreeShot.stop()
                    } catch (e: android.content.ActivityNotFoundException) {
                        Toast.makeText(context, R.string.shot_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        Tools123ActionRow(
            icon = Tools123Icons.copy,
            label = stringResource(R.string.shot_copy),
            enabled = !busy,
        ) {
            busy = true
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    val uri = shotUri(context, shot) ?: return@withContext false
                    try {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newUri(context.contentResolver, "image", uri))
                        true
                    } catch (e: SecurityException) {
                        false
                    }
                }
                busy = false
                Toast.makeText(context, if (copied) R.string.shot_copied else R.string.shot_failed, Toast.LENGTH_SHORT).show()
                if (copied) FreeShot.stop()
            }
        }
    }
}

private sealed interface ShotPhase {
    data object Picking : ShotPhase
    data class Capturing(val area: Rect) : ShotPhase
    data class Ready(val bitmap: Bitmap) : ShotPhase
}

/** The rectangle between the two ends of a drag, or null before one started. */
private fun pickArea(from: Offset?, to: Offset?): Rect? {
    if (from == null || to == null) return null
    return Rect(
        left = minOf(from.x, to.x),
        top = minOf(from.y, to.y),
        right = maxOf(from.x, to.x),
        bottom = maxOf(from.y, to.y),
    )
}

/** The window's own pixels, or null when the copy could not be made. */
private suspend fun grabWindow(activity: Activity, area: Rect): Bitmap? = suspendCancellableCoroutine { done ->
    val decor = activity.window.decorView
    val width = decor.width
    val height = decor.height
    if (width <= 0 || height <= 0) {
        done.resume(null)
        return@suspendCancellableCoroutine
    }
    val bounds = android.graphics.Rect(area.left.toInt(), area.top.toInt(), area.right.toInt(), area.bottom.toInt())
    if (!bounds.intersect(0, 0, width, height)) {
        done.resume(null)
        return@suspendCancellableCoroutine
    }
    val full = try {
        Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
    } catch (e: OutOfMemoryError) {
        done.resume(null)
        return@suspendCancellableCoroutine
    }
    try {
        PixelCopy.request(activity.window, bounds, full, { result ->
            if (!done.isActive) full.recycle() else if (result == PixelCopy.SUCCESS) done.resume(full) else {
                full.recycle()
                done.resume(null)
            }
        }, Handler(Looper.getMainLooper()))
    } catch (e: Exception) {
        full.recycle()
        done.resume(null)
    }
}

/** Writes the picture into the pictures collection, so it shows up in the gallery. */
private fun saveToGallery(context: Context, bitmap: Bitmap): Boolean {
    val name = "NibFox-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NibFox")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = try {
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    } catch (e: Exception) {
        return false
    }
    return try {
        val written = resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } == true
        if (!written) {
            resolver.delete(uri, null, null)
            return false
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) > 0)
        true
    } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        false
    }
}

/** A shareable uri for the picture, in the cache the file provider exposes. */
private fun shotUri(context: Context, bitmap: Bitmap): android.net.Uri? = try {
    val dir = File(context.cacheDir, SHOT_DIR).apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 86_400_000L
    dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    val file = File(dir, "shot-" + System.currentTimeMillis() + ".png")
    check(FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) })
    FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
} catch (e: Exception) {
    null
}

/** Must match the <cache-path> entry in res/xml/file_paths.xml. */
private const val SHOT_DIR = "free-shots"
