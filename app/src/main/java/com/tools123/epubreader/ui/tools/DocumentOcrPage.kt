package com.tools123.epubreader.ui.tools

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.ocr.DownloadedOcrModels
import com.tools123.epubreader.data.ocr.DocumentOcr
import com.tools123.epubreader.ui.design.Tools123BackBar
import kotlinx.coroutines.*
import java.io.File
import android.widget.Toast
import com.tools123.epubreader.ui.design.Tools123OutlineButton

@Composable
internal fun DocumentOcrPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Pair<Bitmap, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var download by remember(selected, attempt) { mutableStateOf<Pair<Long, Long>?>(null) }
    val firstUse by produceState(false, attempt, busy) {
        value = withContext(Dispatchers.IO) {
            !DownloadedOcrModels.isCached(context, DocumentOcr.ORIENTATION_MODEL)
        }
    }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var currentPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    fun useImage(uri: Uri, photo: File? = null) {
        currentPhoto?.let { File(it).delete() }
        currentPhoto = photo?.absolutePath
        selected = uri.toString()
        attempt++
    }
    fun leave() {
        currentPhoto?.let { File(it).delete() }
        onBack()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) useImage(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingPhoto?.let(::File)
        pendingPhoto = null
        if (file != null) {
            if (success && file.length() > 0) useImage(cameraCaptureUri(context, file), file)
            else {
                file.delete()
                if (success) Toast.makeText(context, R.string.tools_error_shot_unreadable, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val takePhoto: () -> Unit = {
        try {
            val file = createCameraCapture(context)
            pendingPhoto = file.absolutePath
            camera.launch(cameraCaptureUri(context, file))
        } catch (e: Exception) {
            pendingPhoto?.let { File(it).delete() }
            pendingPhoto = null
            Toast.makeText(context, R.string.tools_error_camera_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(selected, attempt) {
        val uri = selected?.let(Uri::parse) ?: return@LaunchedEffect
        busy = true
        failed = false
        result = null
        try {
            result = withContext(Dispatchers.IO) {
                withContext(Dispatchers.Default) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) + 2047) / 2048)
                        decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
                    }
                    val job = currentCoroutineContext()
                    val argb = if (image.config == Bitmap.Config.ARGB_8888) image else image.copy(Bitmap.Config.ARGB_8888, false)
                    DocumentOcr(context, onDownload = { bytes, size ->
                        job.ensureActive()
                        download = if (size > 0) bytes to size else null
                    }) { job.ensureActive() }.recognize(argb)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("DocumentOcr", "Recognition failed", e)
            failed = true
        } finally {
            busy = false
        }
    }
    BackHandler(onBack = ::leave)
    val chooseImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    Column(Modifier.fillMaxSize()) {
        Tools123BackBar(stringResource(R.string.tools_document_ocr), ::leave)
        val output = result
        if (output == null) {
            Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val transfer = download.takeIf { busy }
                    if (transfer != null) {
                        LinearProgressIndicator(progress = { transfer.first.toFloat() / transfer.second },
                            modifier = Modifier.fillMaxWidth())
                    } else if (busy) CircularProgressIndicator()
                    else Image(painterResource(R.drawable.ic_tool_document_ocr), null, Modifier.size(56.dp))
                    Text(stringResource(when {
                        transfer != null -> R.string.ocr_downloading_model
                        busy -> R.string.tools_ocr_scanning
                        failed -> R.string.document_ocr_failed
                        else -> R.string.ocr_image_hint
                    }), style = MaterialTheme.typography.bodyLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (transfer != null) {
                        Text(stringResource(R.string.ocr_model_bytes, transfer.first / 1e6, transfer.second / 1e6))
                    } else if (!busy && firstUse) {
                        Text(stringResource(R.string.ocr_first_download), style = MaterialTheme.typography.bodyMedium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    if (!busy) Text(stringResource(R.string.ocr_layout_hint), style = MaterialTheme.typography.bodySmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (!busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Tools123OutlineButton(stringResource(R.string.ocr_choose_image), chooseImage)
                        Tools123OutlineButton(stringResource(R.string.ocr_take_photo), takePhoto)
                    }
                }
            }
        } else {
            val (image, text) = output
            var previewOpen by remember(output) { mutableStateOf(false) }
            if (previewOpen) androidx.compose.ui.window.Dialog(onDismissRequest = { previewOpen = false }) {
                Surface(shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.End) {
                        Image(image.asImageBitmap(), stringResource(R.string.ocr_page_preview),
                            Modifier.fillMaxWidth().heightIn(max = 480.dp))
                        TextButton(onClick = { previewOpen = false }) { Text(stringResource(R.string.action_close)) }
                    }
                }
            }
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(onClick = { previewOpen = true }, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
                        Image(image.asImageBitmap(), stringResource(R.string.ocr_page_preview), Modifier.size(80.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.ocr_page_preview), style = MaterialTheme.typography.titleSmall)
                        Row {
                            TextButton(onClick = chooseImage) { Text(stringResource(R.string.ocr_change_image)) }
                            TextButton(onClick = takePhoto) { Text(stringResource(R.string.ocr_take_photo)) }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ocr_result_heading), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
                if (text.isNotBlank()) TextButton(onClick = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("OCR", text))
                }) { Text(stringResource(R.string.action_copy)) }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            key(attempt) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                    SelectionContainer {
                        Text(text.ifBlank { stringResource(R.string.tools_error_no_text_found) },
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
