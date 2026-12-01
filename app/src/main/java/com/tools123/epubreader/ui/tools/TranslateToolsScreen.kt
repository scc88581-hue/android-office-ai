package com.tools123.epubreader.ui.tools

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.scan.CodeKind
import com.tools123.epubreader.data.scan.CodeScanner
import com.tools123.epubreader.ui.Routes
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123OutlineButton
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Plate
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

internal const val MAX_IMAGE_BYTES = 30 * 1024 * 1024
internal const val CAPTURE_MAX_AGE_MS = 60 * 60 * 1000L

// The camera is handed a content URI, so the cache directory behind it has to stay in sync with
// the <cache-path> entry in res/xml/file_paths.xml. CameraShareTest checks both sides.
internal const val CAPTURE_DIR = "captures"
internal const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"

internal sealed interface ImageRead {
    class Ok(val bytes: ByteArray) : ImageRead
    object TooLarge : ImageRead
    object Failed : ImageRead
}

internal fun readImageBytes(context: Context, uri: Uri): ImageRead = try {
    val stream = context.contentResolver.openInputStream(uri)
        ?: return ImageRead.Failed
    stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_IMAGE_BYTES) return ImageRead.TooLarge
            out.write(buffer, 0, read)
        }
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) ImageRead.Failed else ImageRead.Ok(bytes)
    }
} catch (e: Exception) {
    ImageRead.Failed
}

internal fun sweepStaleCaptures(
    dir: File,
    now: Long = System.currentTimeMillis(),
) {
    val cutoff = now - CAPTURE_MAX_AGE_MS
    dir.listFiles()?.forEach { file ->
        if (file.isFile && file.lastModified() < cutoff) {
            runCatching { file.delete() }
        }
    }
}

internal fun createCameraCapture(context: Context): File {
    val dir = File(context.cacheDir, CAPTURE_DIR).apply { mkdirs() }
    sweepStaleCaptures(dir)
    return File.createTempFile("capture", ".jpg", dir)
}

internal fun cameraCaptureUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}$FILE_PROVIDER_AUTHORITY_SUFFIX", file)

@Composable
fun TranslateToolsScreen(
    container: AppContainer,
    onOpenSettings: () -> Unit,
    pendingTool: String? = null,
    onToolOpened: () -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
) {
    val vm: TranslateToolsViewModel = viewModel(
        factory = TranslateToolsViewModel.factory(container),
    )
    val state by vm.state.collectAsState()
    androidx.compose.runtime.DisposableEffect(vm) { onDispose { vm.clear() } }
    val docVm: DocumentToolsViewModel = viewModel(factory = DocumentToolsViewModel.factory(container))
    val docState by docVm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveCopy = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(docState.outgoingMime ?: "application/octet-stream"),
    ) { uri -> docVm.finishOutgoing(uri) }
    LaunchedEffect(docState.outgoingName) {
        docState.outgoingName?.let(saveCopy::launch)
    }

    var pendingCapture by remember { mutableStateOf<File?>(null) }
    var pendingFlow by remember { mutableStateOf(ToolFlow.IMAGE_TRANSLATE) }
    val mergeLineBreaks = rememberMergeLineBreaks()
    var pastedText by remember { mutableStateOf("") }
    var showDocumentOcr by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showText by remember { mutableStateOf(false) }
    LaunchedEffect(showText) { if (showText) vm.prewarmTranslation() }
    var copiedFor by remember { mutableStateOf<String?>(null) }
    var codeBytes by remember { mutableStateOf<ByteArray?>(null) }
    var photoFromCamera by remember { mutableStateOf(false) }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
    val textConfig by vm.config.collectAsState()

    // The text page translates while typing: a pause of 500ms starts the request.
    LaunchedEffect(showText, pastedText, mergeLineBreaks.value, textConfig.sourceLanguage, textConfig.targetLanguage) {
        if (!showText) return@LaunchedEffect
        // Stop obsolete work immediately; debounce only the replacement request.
        vm.cancel()
        if (pastedText.isNotBlank()) delay(500)
        vm.translateLive(pastedText, mergeLineBreaks.value)
    }

    val shotTooLargeMessage = stringResource(R.string.tools_error_shot_too_large)
    val shotUnreadableMessage = stringResource(R.string.tools_error_shot_unreadable)
    val pickedTooLargeMessage = stringResource(R.string.tools_error_picked_too_large)
    val pickedUnreadableMessage = stringResource(R.string.tools_error_picked_unreadable)
    val tempFileFailedMessage = stringResource(R.string.tools_error_temp_file)
    val cameraUnavailableMessage = stringResource(R.string.tools_error_camera_unavailable)
    val translationClipLabel = stringResource(R.string.tools_translation)
    val answerClipLabel = stringResource(R.string.tools_answer)
    val codeClipLabel = stringResource(R.string.tools_code_result)

    var cropBytes by remember { mutableStateOf<ByteArray?>(null) }
    var cropFlow by remember { mutableStateOf(ToolFlow.IMAGE_TRANSLATE) }

    val sendFor: (ByteArray, ToolFlow) -> Unit = { bytes, flow ->
        when (flow) {
            ToolFlow.CODE_SCAN -> { codeBytes = bytes; vm.scanCodes(bytes) }
            else -> {
                photoBytes = bytes
                vm.translateImage(bytes)
            }
        }
    }

    LaunchedEffect(copiedFor) {
        if (copiedFor != null) {
            delay(2000)
            copiedFor = null
        }
    }

    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingCapture
        pendingCapture = null
        val flow = pendingFlow
        if (file == null) return@rememberLauncherForActivityResult
        if (!success) {
            file.delete()
            return@rememberLauncherForActivityResult
        }
        if (file.length() > MAX_IMAGE_BYTES) {
            file.delete()
            vm.fail(shotTooLargeMessage)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { file.readBytes() }.getOrNull()
            }
            file.delete()
            if (bytes != null && bytes.isNotEmpty()) {
                cropFlow = flow
                cropBytes = bytes
            } else {
                vm.fail(shotUnreadableMessage)
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flow = pendingFlow
        scope.launch {
            val read = withContext(Dispatchers.IO) { readImageBytes(context, uri) }
            when (read) {
                is ImageRead.Ok -> {
                    cropFlow = flow
                    cropBytes = read.bytes
                }
                ImageRead.TooLarge -> vm.fail(pickedTooLargeMessage)
                ImageRead.Failed -> vm.fail(pickedUnreadableMessage)
            }
        }
    }

    val launchCamera: (ToolFlow) -> Unit = { flow ->
        if (flow == ToolFlow.IMAGE_TRANSLATE) photoFromCamera = true
        if (flow == ToolFlow.IMAGE_TRANSLATE || flow == ToolFlow.CODE_SCAN) vm.prewarmTranslation()
        val file = runCatching { createCameraCapture(context) }.getOrNull()
        if (file == null) {
            vm.fail(tempFileFailedMessage)
        } else {
            pendingFlow = flow
            pendingCapture = file
            runCatching {
                val uri = cameraCaptureUri(context, file)
                takePicture.launch(uri)
            }.onFailure {
                pendingCapture = null
                file.delete()
                vm.fail(cameraUnavailableMessage)
            }
        }
    }

    val launchGallery: (ToolFlow) -> Unit = { flow ->
        if (flow == ToolFlow.IMAGE_TRANSLATE) photoFromCamera = false
        if (flow == ToolFlow.IMAGE_TRANSLATE || flow == ToolFlow.CODE_SCAN) vm.prewarmTranslation()
        pendingFlow = flow
        pickImage.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    // A quick tile on the Files page asks for one of these flows by name. The ask is spent the moment
    // it is carried out, so coming back to this page does not open the camera a second time.
    LaunchedEffect(pendingTool) {
        val tool = pendingTool ?: return@LaunchedEffect
        when (tool) {
            "floating_paste" -> {
                showText = true
                pastedText = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            }
            Routes.TOOL_PHOTO -> launchCamera(ToolFlow.IMAGE_TRANSLATE)
            Routes.TOOL_TEXT -> showText = true
            Routes.TOOL_QR -> launchCamera(ToolFlow.CODE_SCAN)
            Routes.TOOL_PDF_SIGN -> docVm.openFiles(ToolJob.SIGN)
            "album_translate" -> launchGallery(ToolFlow.IMAGE_TRANSLATE)
            "code_album" -> launchGallery(ToolFlow.CODE_SCAN)
            "album_pdf" -> docVm.openAlbum()
            else -> {
                val job = if (tool.startsWith("doc_")) runCatching { ToolJob.valueOf(tool.removePrefix("doc_")) }.getOrNull() else null
                if (job != null) docVm.openFiles(job) else return@LaunchedEffect
            }
        }
        onToolOpened()
    }

    val copyText: (String, String) -> Unit = { text, label ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            copiedFor = label
        }
    }

    cropBytes?.let { picture ->
        ImageCrop(
            bytes = picture,
            onUse = { cropped ->
                val flow = cropFlow
                cropBytes = null
                sendFor(cropped, flow)
            },
            onCancel = { cropBytes = null },
        )
        return
    }

    codeBytes?.let { picture ->
        CodeResultPage(picture, state, onBack = { codeBytes = null; vm.clear() }, onOpenUrl = onOpenUrl)
        return
    }
    photoBytes?.let { picture ->
        PhotoTranslatePage(
            bytes = picture,
            state = state,
            onBack = {
                photoBytes = null
                vm.clear()
            },
            onRetry = { vm.retry(supported = true) },
            onReplace = { if (photoFromCamera) launchCamera(ToolFlow.IMAGE_TRANSLATE) else launchGallery(ToolFlow.IMAGE_TRANSLATE) },
            onOpenUrl = onOpenUrl,
        )
        return
    }


    if (showDocumentOcr) {
        DocumentOcrPage { showDocumentOcr = false }
        return
    }
    if (showText) {
        TextTranslatePage(
            vm = vm,
            state = state,
            config = textConfig,
            draft = pastedText,
            onDraftChange = { pastedText = it },
            onBack = {
                showText = false
                vm.cancel()
                vm.stopSpeaking()
            },
            onOpenSettings = onOpenSettings,
            onPhoto = { launchCamera(ToolFlow.IMAGE_TRANSLATE) },
            onAlbum = { launchGallery(ToolFlow.IMAGE_TRANSLATE) },
            onCopy = { copyText(it, translationClipLabel) },
            copied = copiedFor == translationClipLabel,
        )
        return
    }

    if (docState.screen != null) {
        DocumentToolDestination(docVm)
        return
    }

    Tools123Page(
        maxContentWidth = 1100.dp,
        topBar = {
            Tools123TopBar(
                title = stringResource(R.string.nav_tools),
                actionContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.gear,
                        description = stringResource(R.string.nav_settings),
                        onClick = onOpenSettings,
                    )
                },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = designMetrics().gutter)
                .padding(bottom = designMetrics().gapWide),
            verticalArrangement = Arrangement.spacedBy(designMetrics().gap),
        ) {
            docState.retryName?.let { name ->
                androidx.compose.material3.TextButton(onClick = docVm::retrySave) { Text(stringResource(R.string.save_result_again, name)) }
            }
            Text(stringResource(R.string.tools_section_recognize), style = MaterialTheme.typography.titleMedium)
            ToolGrid(
                tiles = listOf(
                    ToolTile(R.string.tools_photo_translate, R.drawable.ic_tool_photo_translate) {
                        launchCamera(ToolFlow.IMAGE_TRANSLATE)
                    },
                    ToolTile(R.string.tools_album_translate, R.drawable.ic_tool_album_translate) {
                        launchGallery(ToolFlow.IMAGE_TRANSLATE)
                    },
                    ToolTile(R.string.tools_text_translate, R.drawable.ic_tool_text_translate) { showText = true },
                    ToolTile(R.string.tools_document_ocr, R.drawable.ic_tool_document_ocr) { showDocumentOcr = true },
                ),
                enabled = !state.busy,
                keepPairs = true,
            )
            if (state.busy) {
                if (state.downloading) {
                    DownloadPackCard(state.downloadBytes, state.downloadTotal)
                } else {
                    ScanningCard()
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(designMetrics().gapTight),
                ) {
                    Tools123ProgressBar(
                        progress = null,
                        modifier = Modifier.weight(1f),
                        height = 3.dp,
                    )
                    Tools123TextButton(label = stringResource(R.string.action_cancel), onClick = vm::cancel)
                }
            }

            state.error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                if (vm.hasLastInput) {
                    Tools123TextButton(
                        label = stringResource(R.string.action_retry),
                        onClick = { vm.retry(supported = true) },
                        icon = Tools123Icons.refresh,
                    )
                }
            }

            DocumentToolsEntry(docVm)
        }
    }
}

@Composable
private fun PhotoTranslatePage(
    bytes: ByteArray,
    state: TranslateToolsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onReplace: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    LaunchedEffect(state.stage) {
        state.stage?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    }
    val image = remember(bytes) { decodeForCrop(bytes)?.asImageBitmap() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var proofread by remember(bytes) { mutableStateOf(false) }
    var fullscreen by remember(bytes) { mutableStateOf(false) }
    var menuAt by remember(bytes) { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var originalSelection by remember(bytes, state.original) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(state.original)) }
    var translationSelection by remember(bytes, state.translation) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(state.translation)) }
    if (fullscreen && image != null) {
        BackHandler { fullscreen = false }
        Tools123Page(topBar = {
            Tools123BackBar(title = stringResource(R.string.tools_photo_translate), onBack = { fullscreen = false })
        }) { PhotoImageViewer(image, if (proofread) state.ocrBoxes else emptyList()) }
        return
    }
    Tools123Page(
        topBar = {
            Tools123BackBar(title = stringResource(R.string.tools_photo_translate), onBack = onBack)
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = designMetrics().gutter)
                .padding(bottom = designMetrics().gapWide),
            verticalArrangement = Arrangement.spacedBy(designMetrics().gap),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .clip(designRadius().card)
                    .background(Color.Black, designRadius().card)
                    .pointerInput(bytes) {
                        // Observe taps without consuming the down event needed by the image's pinch handler.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var tap = true
                            var position = down.position
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size > 1 || event.changes.any {
                                    it.isConsumed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop
                                }) tap = false
                                position = event.changes.first().position
                            } while (event.changes.any { it.pressed })
                            if (tap) menuAt = position
                        }
                    },
            ) {
                if (proofread && image != null) {
                    PhotoImageViewer(image, state.ocrBoxes)
                } else if (image != null) {
                    Image(
                        bitmap = image,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
                menuAt?.let { point ->
                    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(point.x.toInt(), point.y.toInt()) }) {
                        androidx.compose.material3.DropdownMenu(expanded = true, onDismissRequest = { menuAt = null }) {
                            androidx.compose.material3.DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.label_view_image)) }, onClick = { menuAt = null; fullscreen = true })
                            androidx.compose.material3.DropdownMenuItem(text = { Text(uiText(com.tools123.epubreader.R.string.label_choose_another_image)) }, onClick = { menuAt = null; onReplace() })
                        }
                    }
                }
                if (state.busy && !state.downloading && state.original.isBlank()) {
                    PhotoScanOverlay()
                }
                if (state.busy && state.downloading) {
                    DownloadPackCard(
                        state.downloadBytes,
                        state.downloadTotal,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    )
                }
            }
            state.stage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error)
                Tools123TextButton(
                    label = stringResource(R.string.action_retry),
                    onClick = onRetry,
                    icon = Tools123Icons.refresh,
                )
            }
            Column(
                Modifier.fillMaxWidth().heightIn(min = 128.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer, designRadius().card).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.tools_translation), style = MaterialTheme.typography.titleSmall)
                    Tools123TextButton(uiText(com.tools123.epubreader.R.string.action_copy), enabled = state.translation.isNotBlank() && !state.busy,
                        onClick = { copyResult(context, uiText(com.tools123.epubreader.R.string.tools_translation), selectedOrAll(translationSelection)) })
                }
                if (state.translation.isNotBlank()) SelectablePhotoText(translationSelection) { translationSelection = it }
                else Text(stringResource(if (state.busy) R.string.image_translation_pending else R.string.image_translation_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.original.isNotBlank() || !state.busy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(state.ocrConfidence?.let { "OCR 结果 · 置信度 ${(it * 100).toInt()}%" } ?: uiText(com.tools123.epubreader.R.string.label_ocr_result))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.ocrBoxes.isNotEmpty()) Tools123TextButton(
                            label = uiText(com.tools123.epubreader.R.string.label_compare_with_original),
                            icon = if (proofread) Tools123Icons.check else null,
                            modifier = Modifier.semantics { selected = proofread },
                            onClick = {
                                proofread = !proofread
                                if (proofread) scope.launch { scroll.animateScrollTo(0) }
                            },
                        )
                        Tools123TextButton(uiText(com.tools123.epubreader.R.string.action_copy), enabled = state.original.isNotBlank(),
                            onClick = { copyResult(context, uiText(com.tools123.epubreader.R.string.label_ocr_result), selectedOrAll(originalSelection)) })
                    }
                }
                SelectablePhotoText(originalSelection) { originalSelection = it }
                resultUrls(state.original).map { it.second }.distinct().forEach { url ->
                    Tools123TextButton(url, onClick = { onOpenUrl(url) })
                }

            }

        }
    }
}

@Composable
private fun PhotoScanOverlay() {
    val transition = rememberInfiniteTransition(label = "photo-scan")
    val y by transition.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "scan-line",
    )
    val scanColor = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val lineY = size.height * y
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, scanColor.copy(alpha = .45f), Color.Transparent)),
            topLeft = androidx.compose.ui.geometry.Offset(0f, lineY - 18f),
            size = androidx.compose.ui.geometry.Size(size.width, 36f),
        )
        drawLine(
            scanColor,
            androidx.compose.ui.geometry.Offset(0f, lineY),
            androidx.compose.ui.geometry.Offset(size.width, lineY),
            3.dp.toPx(),
        )
    }
}

@Composable
private fun ScanningCard() {
    val transition = rememberInfiniteTransition(label = "ocr-scan")
    val y by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse), label = "scan-line")
    val scanColor = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(designRadius().card)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().card),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val lineY = size.height * y
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, scanColor.copy(alpha = .35f), Color.Transparent)), topLeft = androidx.compose.ui.geometry.Offset(0f, lineY - 14f), size = androidx.compose.ui.geometry.Size(size.width, 28f))
            drawLine(scanColor, androidx.compose.ui.geometry.Offset(0f, lineY), androidx.compose.ui.geometry.Offset(size.width, lineY), 2.dp.toPx())
        }
    }
}

@Composable
private fun DownloadPackCard(bytes: Long, total: Long, modifier: Modifier = Modifier) {
    Tools123Plate(
        modifier = modifier.fillMaxWidth(),
        fill = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        shape = designRadius().tile,
        contentPadding = 14.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.tools_ai_pack_downloading), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.tools_ai_pack_progress, packMegabytes(bytes), packMegabytes(total)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val fraction = if (total > 0L) bytes.toFloat() / total else 0f
            Tools123ProgressBar(
                progress = fraction.coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
                height = 3.dp,
            )
        }
    }
}

private fun packMegabytes(bytes: Long): String =
    if (bytes <= 0L) "--" else "%.1f MB".format(java.util.Locale.US, bytes / 1024.0 / 1024.0)

@Composable
private fun PictureButtons(
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(designMetrics().gap),
    ) {
        Tools123Button(
            label = stringResource(R.string.tools_camera),
            onClick = onCamera,
            modifier = Modifier.weight(1f),
            enabled = enabled,
            icon = Tools123Icons.camera,
        )
        Tools123OutlineButton(
            label = stringResource(R.string.tools_gallery),
            onClick = onGallery,
            modifier = Modifier.weight(1f),
            enabled = enabled,
            icon = Tools123Icons.images,
        )
    }
}

@Composable
private fun codeTitle(format: String): String = when (CodeScanner.codeKind(format)) {
    CodeKind.QR -> stringResource(R.string.tools_code_kind_qr)
    CodeKind.MATRIX -> stringResource(R.string.tools_code_kind_matrix, format)
    CodeKind.LINEAR -> stringResource(R.string.tools_code_kind_linear, format)
}

@Composable
internal fun ResultCard(
    title: String,
    body: String,
    onCopy: () -> Unit,
    copied: Boolean,
) {
    Tools123Plate(
        modifier = Modifier.fillMaxWidth(),
        fill = MaterialTheme.colorScheme.surfaceContainer,
        contentPadding = 14.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(designMetrics().gapTight),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // The copy answer: the button itself changes, so the plate does not need a second line.
                Tools123TextButton(
                    label = if (copied) stringResource(R.string.tools_copied) else stringResource(R.string.action_copy),
                    onClick = onCopy,
                    icon = if (copied) Tools123Icons.check else Tools123Icons.copy,
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}
