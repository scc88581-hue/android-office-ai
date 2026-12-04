package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.pdf.PdfProgress
import com.tools123.epubreader.ui.i18n.uiText

import com.tools123.epubreader.R
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.MotionEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.OfficeDocumentCheck
import com.tools123.epubreader.data.prefs.AppAppearance
import com.tools123.epubreader.data.prefs.PdfPaper
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.ui.design.*
import com.tools123.epubreader.ui.theme.ReaderColors
import com.tools123.epubreader.ui.theme.ResolvedColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

internal data class CraftKeyboardGeometry(val overlap: Int, val layoutHeight: Int)

internal fun craftKeyboardGeometry(
    windowHeight: Int,
    webTop: Int,
    webHeight: Int,
    navigationBarHeight: Int,
    imeHeight: Int,
): CraftKeyboardGeometry {
    val keyboardTop = windowHeight - imeHeight
    val overlap = (webTop + webHeight - keyboardTop).coerceIn(0, imeHeight)
    // The reader fills the window down to the navigation bar when the IME is closed.
    val layoutHeight = (windowHeight - navigationBarHeight - webTop).coerceAtLeast(0)
    return CraftKeyboardGeometry(overlap, layoutHeight)
}

/** Craft owns the mobile document UI. Android owns the document path and save lifecycle. */
@Composable
fun CraftReader(book: BookEntity, onBack: () -> Unit, engine: CraftEngine, onOpened: suspend () -> Unit, readingStyle: ReadingStyle = ReadingStyle(), jumpPage: Int? = null, jumpFraction: Double = 0.0, onJumpConsumed: () -> Unit = {}, onSearch: (() -> Unit)? = null, container: AppContainer? = null, onOpenBook: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOpened by rememberUpdatedState(onOpened)
    var attempt by remember { mutableIntStateOf(0) }
    var validated by remember(book.id, attempt) { mutableStateOf(false) }
    var opened by remember(book.id, attempt) { mutableStateOf(false) }
    var error by remember(book.id, attempt) { mutableStateOf<String?>(null) }
    var slow by remember(book.id, attempt) { mutableStateOf(false) }
    var parkedDocument by remember(book.id, attempt) { mutableStateOf(false) }
    var reveal by remember(book.id, attempt) { mutableStateOf(false) }
    var paperReady by remember(book.id, attempt) { mutableStateOf(false) }
    var editing by remember(book.id) { mutableStateOf(false) }
    var pdfCanPaste by remember(book.id, attempt) { mutableStateOf(false) }
    var pdfCanCopy by remember(book.id, attempt) { mutableStateOf(false) }
    var selectionMode by remember(book.id) { mutableStateOf("single") }
    var interactionMode by remember(book.id, attempt) { mutableStateOf("read") }
    val clipboard = remember(context) { context.getSystemService(android.content.ClipboardManager::class.java) }
    var systemPasteAvailable by remember { mutableStateOf(false) }
    var systemClipStamp by remember { mutableLongStateOf(0L) }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    DisposableEffect(clipboard, engine, interactionMode, windowFocused) {
        fun refresh() {
            val description = clipboard.primaryClipDescription
            systemPasteAvailable = PdfSystemClipboard.mayPaste(description)
            systemClipStamp = description?.timestamp ?: 0L
        }
        val listening = engine == CraftEngine.PDF && interactionMode in setOf("edit", "select") && windowFocused
        val listener = android.content.ClipboardManager.OnPrimaryClipChangedListener { refresh() }
        if (listening) {
            clipboard.addPrimaryClipChangedListener(listener)
            refresh()
        } else systemPasteAvailable = false
        onDispose { if (listening) clipboard.removePrimaryClipChangedListener(listener) }
    }
    var readingBarsHidden by remember(book.id, attempt) { mutableStateOf(false) }
    var wordBarVisible by remember(book.id) { mutableStateOf(true) }
    val swipeOrigin = remember(book.id) { FloatArray(2) }
    var webMenuOpen by remember(book.id) { mutableStateOf(false) }
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= 600
    val readerActivity = remember(context) { context.findReaderActivity() }
    val activity = readerActivity as? com.tools123.epubreader.MainActivity
    // Keep every Craft viewport stable while IME covers it. The shared host moves
    // only an obscured caret, instead of resizing/re-fitting each engine's pages.
    val keepPageHeight = true
    DisposableEffect(activity, engine, keepPageHeight) {
        if (engine == CraftEngine.PDF) activity?.pdfOwnsIme = true
        val window = activity?.window
        val previous = window?.attributes?.softInputMode
        if (keepPageHeight && window != null) {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        onDispose {
            if (engine == CraftEngine.PDF) activity?.pdfOwnsIme = false
            if (keepPageHeight && window != null && previous != null) window.setSoftInputMode(previous)
        }
    }
    val density = LocalDensity.current
    val currentIme = WindowInsets.ime.getBottom(density)
    @OptIn(ExperimentalLayoutApi::class)
    val keyboardPx = if (engine == CraftEngine.PDF) {
        // Reveal the caret at the start of the opening animation. Hold the pan until dismissal.
        maxOf(currentIme, WindowInsets.imeAnimationTarget.getBottom(density))
    } else currentIme
    // Document readers share their paper preference independently of EPUB reading styles.
    val appearance = remember(container) {
        container?.appearance ?: com.tools123.epubreader.Tools123ReaderApp.instance.container.appearance
    }
    val appMode by appearance.mode.collectAsState()
    val pdfPaper by appearance.pdfPaper.collectAsState()
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val originalColors = interactionMode == "edit"
    val scanPreference by appearance.pdfScanNegative.collectAsState()
    val scanNegative = engine == CraftEngine.PDF && scanPreference && !originalColors
    val displayPaper = when {
        originalColors -> PdfPaper.WHITE
        scanNegative -> PdfPaper.DARK
        else -> pdfPaper
    }
    val documentStyle = remember(readingStyle, displayPaper, appMode, systemDark) {
        readingStyle.copy(
            theme = when (displayPaper) {
                PdfPaper.WHITE -> ReaderTheme.WHITE
                PdfPaper.PAPER -> ReaderTheme.PAPER
                PdfPaper.DARK -> ReaderTheme.DARK
                PdfPaper.FOLLOW_APP -> when (appMode) {
                    AppAppearance.LIGHT -> ReaderTheme.WHITE
                    AppAppearance.DARK -> ReaderTheme.DARK
                    AppAppearance.SYSTEM -> if (systemDark) ReaderTheme.DARK else ReaderTheme.WHITE
                }
            },
            // Dimming and ink presets exist to tame a novel at night; a document keeps its paper
            // exactly as chosen, so these never tint a page the reader did not ask to tint.
            brightness = 1f,
            textColor = com.tools123.epubreader.data.prefs.TextColorOption.THEME,
        )
    }
    val readerColors = remember(documentStyle) { ReaderColors.resolve(documentStyle) }
    val readerDark = documentStyle.theme == ReaderTheme.DARK || documentStyle.theme == ReaderTheme.KINDLE
    DisposableEffect(activity) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        activity?.readerImmersive = true
        bars?.show(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity?.readerImmersive = false
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            bars?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity, readerColors, readerDark) {
        activity?.documentPaper = Color(android.graphics.Color.parseColor(readerColors.bg))
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.isAppearanceLightStatusBars = !readerDark
        bars?.isAppearanceLightNavigationBars = !readerDark
        onDispose { activity?.documentPaper = Color.Unspecified }
    }
    var working by remember { mutableStateOf(false) }
    var ocrProgress by remember(book.id) { mutableStateOf<PdfProgress?>(null) }
    var ocrPreview by remember(book.id) { mutableStateOf<com.tools123.epubreader.data.pdf.PdfOcrPreview?>(null) }
    var ocrJob by remember(book.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var legacyCopy by remember(book.id) { mutableStateOf<Pair<String, BookEntity>?>(null) }
    var trimmed by remember(book.id, attempt) { mutableStateOf(false) }
    val cropZoomGesture = remember(context, book.id, trimmed) {
        if (!trimmed) null else android.view.ScaleGestureDetector(context,
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private var changed = false
                private var toast: android.widget.Toast? = null
                override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
                    changed = false
                    return true
                }
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    if (detector.scaleFactor != 1f) changed = true
                    return true
                }
                override fun onScaleEnd(detector: android.view.ScaleGestureDetector) {
                    if (changed) {
                        toast?.cancel()
                        toast = android.widget.Toast.makeText(context, R.string.pdf_crop_width_locked,
                            android.widget.Toast.LENGTH_SHORT).also { it.show() }
                    }
                }
            }).apply { isQuickScaleEnabled = false }
    }
    var exportPrompt by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    var unsaved by remember(book.id) { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var outgoing by rememberSaveable(book.id) { mutableStateOf<File?>(null) }
    var proposedName by rememberSaveable(book.id) { mutableStateOf("") }
    var exportedLocation by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    val batchFiles = remember(book.id) { mutableStateListOf<PublishedCraftFile>() }
    var batchFinished by remember(book.id) { mutableStateOf(false) }
    var batchError by remember(book.id) { mutableStateOf<String?>(null) }
    var editorFileCallback by remember { mutableStateOf<android.webkit.ValueCallback<Array<android.net.Uri>>?>(null) }
    val editorFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = editorFileCallback
        editorFileCallback = null
        callback?.onReceiveValue(android.webkit.WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    }
    DisposableEffect(book.id) {
        onDispose {
            editorFileCallback?.onReceiveValue(null)
            editorFileCallback = null
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val documentFormat = book.documentFormat ?: engine.format
    var choosingExportFolder by rememberSaveable(book.id) { mutableStateOf(false) }
    var exportFailure by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    fun saveExport(copy: File, name: String, tree: Uri? = null, subdirectory: String? = null, finished: ((Boolean) -> Unit)? = null) {
        var published = false
        scope.launch {
            try {
                val output = withContext(Dispatchers.IO) { saveCraftExport(context, name, copy, tree, subdirectory) }
                if (finished == null) exportedLocation = output.location else batchFiles.add(output)
                published = true
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                Log.e("CraftReader", "Export failed", e)
                val message = uiText(if (e is ExportNamesExhausted) com.tools123.epubreader.R.string.export_duplicate_limit
                    else com.tools123.epubreader.R.string.ui_export_failed_try_again)
                if (finished == null) exportFailure = message else batchError = message
            }
        }.invokeOnCompletion { copy.delete(); finished?.invoke(published) }
    }
    val pickExportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        choosingExportFolder = false
        val copy = outgoing
        outgoing = null
        if (tree != null && copy != null) saveExport(copy, proposedName, tree) else copy?.delete()
    }
    var session by remember(book.id, attempt) { mutableStateOf<CraftSession?>(null) }
    // AppNav can resize Office readers before the keyboard reaches the WebView.
    val latestIme by rememberUpdatedState(keyboardPx)
    @OptIn(ExperimentalLayoutApi::class)
    val navigationBarPx = WindowInsets.navigationBarsIgnoringVisibility.getBottom(density)
    val latestNavigationBar by rememberUpdatedState(navigationBarPx)
    var syncKeyboard by remember(session) { mutableStateOf<(() -> Unit)?>(null) }
    DisposableEffect(session, density, opened) {
        val active = session
        val web = active?.web
        if (web == null) return@DisposableEffect onDispose {}
        var lastGeometry: CraftKeyboardGeometry? = null
        val location = IntArray(2)
        fun update() {
            if (active.discarded || !web.isAttachedToWindow || web.height == 0) return
            web.getLocationInWindow(location)
            val geometry = craftKeyboardGeometry(web.rootView.height, location[1], web.height, latestNavigationBar, latestIme)
            if (geometry == lastGeometry) return
            lastGeometry = geometry
            val overlap = with(density) { geometry.overlap.toDp().value }
            val layoutHeight = with(density) { geometry.layoutHeight.toDp().value }
            web.evaluateJavascript("window.craftKeyboard&&window.craftKeyboard($overlap,$layoutHeight)", null)
        }
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener { update() }
        web.viewTreeObserver.addOnGlobalLayoutListener(listener)
        syncKeyboard = ::update
        update()
        onDispose {
            if (web.viewTreeObserver.isAlive) web.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            syncKeyboard = null
        }
    }
    LaunchedEffect(keyboardPx, navigationBarPx, syncKeyboard) { syncKeyboard?.invoke() }
    val locations = remember { context.getSharedPreferences("office_locations", android.content.Context.MODE_PRIVATE) }
    var positionIdentity by remember(book.id) { mutableStateOf("") }
    var viewRestored by remember(session) { mutableStateOf(false) }
    var viewInteraction by remember(session) { mutableIntStateOf(0) }
    suspend fun captureView(active: CraftSession): Boolean {
        val result = active.command("viewState")
        if (active !== session || active.discarded) return unsaved
        val dirty = active.savePending || result.getBoolean("dirty")
        result.remove("dirty")
        if (engine != CraftEngine.PDF && viewRestored && positionIdentity.isNotEmpty()) {
            result.put("identity", positionIdentity)
            val encoded = result.toString()
            if (locations.getString(book.id, null) != encoded) locations.edit().putString(book.id, encoded).apply()
        }
        unsaved = dirty
        return dirty
    }
    val file = remember(book.filePath) { File(book.filePath) }
    val target = file
    val canSaveOriginal = remember(target, documentFormat, engine) {
        documentFormat == engine.format && target.extension.equals(engine.extension, true) && target.canWrite() && target.parentFile?.canWrite() == true &&
            !target.canonicalFile.toPath().startsWith(File(context.applicationInfo.dataDir).canonicalFile.toPath()) &&
            !com.tools123.epubreader.Tools123ReaderApp.instance.container.zipArchives.isExtraction(target)
    }
    val editFile = remember(book.id, attempt) { arrayOfNulls<CraftEditFile>(1) }
    DisposableEffect(editFile) { onDispose { editFile[0]?.close() } }
    suspend fun acquireEditFile(): CraftEditFile {
        editFile[0]?.let { return it }
        val expected = positionIdentity.substringAfterLast(':')
        var acquired: CraftEditFile? = null
        try {
            val edit = withContext(Dispatchers.IO) {
                CraftEditFile.open(target, expected, engine).also { acquired = it }
            }
            editFile[0] = edit
            return edit
        } catch (failure: Throwable) {
            acquired?.close()
            throw failure
        }
    }
    fun command(action: String, params: JSONObject = JSONObject(), done: (JSONObject) -> Unit = {}) {
        val active = session ?: return
        if (working || !opened) return
        scope.launch {
            working = true
            try {
                if (action == "interactionMode" && canSaveOriginal && (params.optString("mode") == "edit" ||
                    (engine != CraftEngine.PDF && params.optString("mode") in setOf("single", "multi", "select")))) {
                    acquireEditFile()
                }
                if (engine == CraftEngine.PDF && action == "interactionMode" && trimmed) {
                    active.command("readingMargins", JSONObject().put("trim", false))
                    trimmed = false
                }
                val result = active.command(action, params)
                if (editing) captureView(active)
                viewInteraction++
                val copied = result.optString("text")
                if (action == "copy" && copied.isNotEmpty()) {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("", copied))
                    if (engine == CraftEngine.WORD) android.widget.Toast.makeText(context, R.string.tools_copied, android.widget.Toast.LENGTH_SHORT).show()
                }
                done(result)
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) { Log.e("CraftReader", "Command $action failed", e); snackbar.showSnackbar(e.message ?: uiText(R.string.label_operation_failed_try_again)) }
            finally { working = false }
        }
    }
    fun paste(info: android.view.inputmethod.InputContentInfo? = null, needsGrant: Boolean = false): Boolean {
        val active = session ?: return false
        if (working || !opened || active.discarded) return false
        if (needsGrant && runCatching { info!!.requestPermission() }.isFailure) return false
        working = true
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val stamp = clipboard.primaryClipDescription?.timestamp ?: 0L
                if (info == null && active.pdfCanPasteObject &&
                    stamp == active.pdfObjectClipSystemTimestamp) {
                    active.command("pasteObject")
                } else {
                    val clip = if (info == null) clipboard.primaryClip else null
                    val items = withContext(Dispatchers.IO) {
                        if (info != null) listOf(PdfSystemClipboard.Payload.Picture(requireNotNull(PdfSystemClipboard.imageBytes(context, info.contentUri))))
                        else PdfSystemClipboard.readAll(context, requireNotNull(clip))
                    }
                    active.paste(items)
                }
                if (editing) captureView(active)
                viewInteraction++
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) {
                Log.e("CraftReader", "PDF paste failed", e)
                snackbar.showSnackbar(uiText(com.tools123.epubreader.R.string.label_operation_failed_try_again))
            } finally {
                if (needsGrant) runCatching { info?.releasePermission() }
                working = false
            }
        }
        return true
    }
    val handlePdfPaste by rememberUpdatedState(::paste)
    DisposableEffect(session) {
        val active = session
        if (active?.engine == CraftEngine.PDF) active.onPdfPaste = { info, grant -> handlePdfPaste(info, grant) }
        onDispose { active?.onPdfPaste = null }
    }
    fun leave(systemBack: Boolean = false) {
        if (session?.discarded == true && error != null) { onBack(); return }
        if (working) return
        val active = session
        if (!opened || active == null || active.discarded) {
            if (unsaved) confirmLeave = true else onBack()
            return
        }
        scope.launch {
            working = true
            try {
                if (engine == CraftEngine.PDF && systemBack &&
                    withTimeoutOrNull(1_000) { active.command("dismissPhoneOverlay").optBoolean("handled") } == true) return@launch
                if (engine != CraftEngine.PDF) {
                    val dismissed = withTimeoutOrNull(1_000) { active.command("dismissOverlay").optBoolean("handled") }
                    if (dismissed == true) return@launch
                    if (systemBack && interactionMode != "read") {
                        try {
                            active.command("interactionMode", JSONObject().put("mode", "read"))
                            captureView(active)
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) {
                            android.widget.Toast.makeText(context, e.message ?: uiText(R.string.label_operation_failed_try_again),
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }
                }
                // A stalled engine must not make the back button look dead: ask about unsaved
                // edits, and if there is no answer treat the document as edited and confirm.
                when (withTimeoutOrNull(3_000) { captureView(active) }) {
                    true -> confirmLeave = true
                    false -> onBack()
                    null -> if (unsaved || editing) confirmLeave = true else onBack()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (unsaved || editing) confirmLeave = true else onBack()
            } finally { working = false }
        }
    }
    BackHandler {
        val active = session
        if (webMenuOpen && active != null && !active.discarded) {
            webMenuOpen = false
            active.web.evaluateJavascript("window.craftMenuClose&&window.craftMenuClose()", null)
        } else leave(systemBack = true)
    }
    val started = remember(book.id, attempt) { android.os.SystemClock.elapsedRealtime() }
    val sourceStem = remember(book.id, book.title, target) {
        val privateInput = file.toPath().startsWith(context.applicationInfo.dataDir.let(::File).toPath())
        if (privateInput) book.title.ifBlank { file.nameWithoutExtension } else file.nameWithoutExtension
    }
    val menuController = remember(book.id, container, attempt) {
        container?.let { containerRef ->
            CraftMenuController(context, book, engine, target, containerRef,
                { session?.takeIf { active -> !active.discarded } }, scope, onOpenBook)
        }
    }
    DisposableEffect(menuController) { onDispose { menuController?.dispose() } }
    LaunchedEffect(session, menuController) {
        val active = session ?: return@LaunchedEffect
        val controller = menuController ?: return@LaunchedEffect
        if (active.discarded) return@LaunchedEffect
        active.onMenu = controller::handle
        active.onMenuStateChange = { webMenuOpen = it }
    }
    fun printPdf() {
        val active = session ?: return
        val owner = activity ?: return
        if (working || !opened) return
        working = true
        scope.launch {
            try {
                val snapshot = active.command(if (engine == CraftEngine.PDF) "printSnapshot" else "exportPdf")
                CraftPdfPrint.start(owner, sourceStem, snapshot, slideDeck = engine == CraftEngine.DECK)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("CraftReader", "Cannot start print job", e)
                scope.launch { snackbar.showSnackbar(e.message ?: uiText(R.string.ui_print_failed_try_again)) }
            } finally { working = false }
        }
    }
    fun startPdfExport(epub: Boolean, recognize: Boolean, known: BookEntity = book, comparison: Boolean = false) {
        val conversions = container?.conversions ?: return
        exportPrompt = null
        if (working || unsaved) return
        working = true
        ocrProgress = PdfProgress()
        ocrJob = scope.launch {
            try {
                val source = if (recognize) conversions.chineseOcr(book, { ocrPreview = it }) { ocrProgress = it } else known
                val output = if (epub) conversions.pdfToEpub(source, book.title, origin = book) {
                    ocrPreview = null
                    ocrProgress = it
                } else source
                if (comparison && activity != null) ComparisonReaderActivity.open(activity, output.id, book.title)
                else onOpenBook(output.id)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(context, e.localizedMessage, android.widget.Toast.LENGTH_LONG).show() }
            finally { ocrProgress = null; ocrPreview = null; working = false }
        }
    }
    fun requestPdfExport(action: String) {
        val active = session ?: return
        val conversions = container?.conversions ?: return
        if (!opened || working || exportPrompt != null) return
        working = true
        scope.launch {
            try {
                if (unsaved || captureView(active)) {
                    android.widget.Toast.makeText(context, R.string.pdf_export_save_first, android.widget.Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val epub = action != "export.ocr"
                val comparison = action == "read.epub"
                val savedEpub = if (epub) conversions.savedEpub(book) else null
                val known = if (savedEpub == null) conversions.ocrForReading(book) else null
                when {
                    savedEpub != null -> if (comparison && activity != null) ComparisonReaderActivity.open(activity, savedEpub.id, book.title)
                        else onOpenBook(savedEpub.id)
                    known == null -> {
                        val previous = conversions.legacyReadingCopy(book, epub)
                        if (previous == null) exportPrompt = action else legacyCopy = action to previous
                    }
                    epub -> {
                        working = false
                        startPdfExport(true, false, known, comparison)
                    }
                    known.id != book.id -> onOpenBook(known.id)
                    else -> android.widget.Toast.makeText(context, File(known.filePath).name, android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(context, e.localizedMessage, android.widget.Toast.LENGTH_LONG).show() }
            finally { if (ocrJob?.isActive != true) working = false }
        }
    }
    fun exportCopy() {
        val active = session ?: return
        if (working || !opened) return
        working = true
        scope.launch {
            try {
                // Keep untouched Office packages byte-for-byte, including features outside the editor.
                val serialize = engine == CraftEngine.PDF || captureView(active)
                val extension = if (serialize) engine.extension else documentFormat.storageExtension
                val result = if (serialize) active.command("save") else null
                outgoing = withContext(Dispatchers.IO) {
                    File.createTempFile("craft-export-", ".$extension", context.cacheDir).also { copy ->
                        try {
                            if (result == null) file.copyTo(copy, overwrite = true)
                            else result.withReplyInput { input -> copy.outputStream().use { input.copyTo(it) } }
                        } catch (e: Throwable) { copy.delete(); throw e }
                    }
                }
                proposedName = "$sourceStem.$extension"
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (e: Exception) {
                Log.e("CraftReader", "Export failed", e)
                snackbar.showSnackbar(uiText(com.tools123.epubreader.R.string.ui_export_failed_try_again))
            } finally { working = false }
        }
    }
    fun saveOriginal(leaveAfterSave: Boolean = false) {
        val active = session ?: return
        if (!canSaveOriginal) return
        if (working || !opened) return
        working = true
        scope.launch {
            var saveReceipt = 0L
            val saveRequest = java.util.UUID.randomUUID().toString()
            var awaitingPdfReceipt = false
            var written = false
            var requiresCopy = false
            try {
                val edit = acquireEditFile()
                active.savePending = true
                awaitingPdfReceipt = engine == CraftEngine.PDF
                val result = active.command("save", JSONObject().put("savingOriginal", true).put("saveRequest", saveRequest))
                if (result.optBoolean("requiresCopy")) {
                    awaitingPdfReceipt = false
                    confirmLeave = false
                    requiresCopy = true
                    android.widget.Toast.makeText(context, R.string.pdf_restored_content_save_copy, android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
                saveReceipt = result.optLong("saveReceipt")
                val savedFingerprint = withContext(Dispatchers.IO) {
                    result.withReplyInput { edit.save(it).also { written = true } }
                }
                positionIdentity = file.canonicalPath + ":" + savedFingerprint
                editFile[0] = null
                active.identity = positionIdentity
                val stillDirty = if (saveReceipt != 0L) {
                    val status = active.command("originalSaveResult", JSONObject().put("receipt", saveReceipt).put("saveRequest", saveRequest).put("written", true))
                    awaitingPdfReceipt = false
                    status.getBoolean("dirty")
                } else false
                active.savePending = stillDirty
                unsaved = stillDirty
                viewInteraction++
                android.widget.Toast.makeText(context, R.string.ui_saved_to_the_original_file,
                    android.widget.Toast.LENGTH_SHORT).show()
                if (leaveAfterSave && !stillDirty && active === session) {
                    confirmLeave = false
                    onBack()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (leaveAfterSave) confirmLeave = false
                Log.e("CraftReader", "Save original failed: $target", e)
                scope.launch { snackbar.showSnackbar(e.message ?: uiText(R.string.label_could_not_save_your_edits_are_still_open_export_a_copy)) }
            } finally {
                if (awaitingPdfReceipt && !active.discarded) {
                    // A large base64 reply can fail decoding before the receipt reaches us.
                    // The request key also releases that snapshot on cancellation or I/O failure.
                    withContext(kotlinx.coroutines.NonCancellable) {
                        val status = runCatching { kotlinx.coroutines.withTimeout(5_000) {
                            active.command("originalSaveResult", JSONObject().put("receipt", saveReceipt).put("saveRequest", saveRequest).put("written", written))
                        } }.getOrNull()
                        if (status != null) {
                            active.savePending = status.optBoolean("dirty", true)
                            unsaved = active.savePending
                        }
                    }
                }
                working = false
                if (requiresCopy) exportCopy()
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current
    var readerForeground by remember { mutableStateOf(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) readerForeground = true
            if (event == Lifecycle.Event.ON_PAUSE) readerForeground = false
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(readerForeground, session?.discarded) {
        if (readerForeground && session?.discarded == true && session?.error == null) {
            session = null
            attempt++
        }
    }
    LaunchedEffect(book.id, attempt) {
        var preview: File? = null
        try {
            val identity = withContext(Dispatchers.IO) {
                require(file.isFile && file.canRead()) { uiText(com.tools123.epubreader.R.string.craft_read_failed) }
                if (documentFormat == BookFormat.CSV) com.tools123.epubreader.data.library.CsvWorkbookPreview.checkSize(file)
                require(file.length() <= 64L * 1024 * 1024) { uiText(com.tools123.epubreader.R.string.ui_this_reader_supports_files_up_to_64_mb) }
                try { OfficeDocumentCheck.validate(file, documentFormat) } catch (e: Exception) { throw java.io.IOException(uiText(com.tools123.epubreader.R.string.craft_format), e) }
                // Hash contents as well as the path: external edits with unchanged size/mtime
                // must never restore a stale cached workbook.
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                }
                file.canonicalPath + ":" + digest.digest().joinToString("") { "%02x".format(it) }
            }
            Log.i("CraftReader", "PERF validation ready=${android.os.SystemClock.elapsedRealtime() - started}ms")
            positionIdentity = identity
            validated = true
            snapshotFlow { readerForeground }.first { it }
            if (documentFormat == BookFormat.CSV) withContext(Dispatchers.IO) {
                preview = com.tools123.epubreader.data.library.CsvWorkbookPreview.create(context.cacheDir, file)
            }
            val workbook = preview
            val active = if (workbook == null) CraftSessionCache.take(context, file, identity, engine,
                if (engine == CraftEngine.PDF) "$sourceStem.pdf" else file.name)
                else CraftSessionCache.take(context, workbook, workbook.absolutePath, engine)
            parkedDocument = active.loaded
            session = active
            fun sync() {
                if (active.discarded && active.error != null) {
                    error = active.error
                    opened = false
                    readingBarsHidden = false
                    unsaved = false
                    confirmLeave = false
                    editorFileCallback = null
                    webMenuOpen = false
                    return
                }
                if (opened && interactionMode != "edit" && active.interactionMode == "edit") {
                    android.widget.Toast.makeText(context, R.string.edit_original_colors, android.widget.Toast.LENGTH_SHORT).show()
                }
                interactionMode = active.interactionMode
                pdfCanCopy = if (engine == CraftEngine.PDF) active.pdfCanCopySelection else active.officeCanCopySelection
                pdfCanPaste = active.pdfCanPasteObject
                if (engine == CraftEngine.PDF && !readingBarsHidden && active.readingBarsHidden) {
                    val hints = context.getSharedPreferences("craft_reader_hints", android.content.Context.MODE_PRIVATE)
                    if (!hints.getBoolean("pdf_show_controls", false)) {
                        hints.edit().putBoolean("pdf_show_controls", true).apply()
                        android.widget.Toast.makeText(context, R.string.pdf_show_controls_hint, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                readingBarsHidden = active.readingBarsHidden
                error = active.error
                if (active.loaded && !opened && error == null) {
                    opened = true
                    if (workbook != null) android.widget.Toast.makeText(context, com.tools123.epubreader.R.string.csv_preview_opened, android.widget.Toast.LENGTH_SHORT).show()
                    Log.i("CraftReader", "PERF reader ready=${android.os.SystemClock.elapsedRealtime() - started}ms")
                    if (!canSaveOriginal && workbook == null) android.widget.Toast.makeText(context,
                        if (documentFormat == BookFormat.DOC) R.string.word_legacy_save_format else R.string.craft_view_only_source,
                        android.widget.Toast.LENGTH_LONG).show()
                    scope.launch { currentOpened() }
                    scope.launch {
                        try {
                            active.command("mode", JSONObject().put("editing", canSaveOriginal).put("interaction", "read"))
                            active.command("interactionMode", JSONObject().put("mode", "read"))
                            editing = canSaveOriginal
                        }
                        catch (e: Exception) { Log.e("CraftReader", "Initialize mobile editor failed", e) }
                    }
                }
            }
            active.onPdfExportRequested = ::requestPdfExport
            active.onSaveRequested = { copy ->
                if (opened && !working) {
                    // A source that cannot be written in place still gets the edits: the copy flow
                    // offers a file to keep instead of doing nothing at all.
                    if (copy || !editing) exportCopy() else saveOriginal()
                }
            }
            active.onFileExported = { name, exported, grouped, attachment, receipt ->
                val extension = name.substringAfterLast('.', engine.extension)
                if (receipt > 0) saveExport(exported, name) { active.finishFileExport(receipt, it) }
                else if (attachment) saveExport(exported, name)
                else if (engine == CraftEngine.PDF && name.endsWith(" (extract).pdf", ignoreCase = true)) {
                    saveExport(exported, "$sourceStem (extract).pdf")
                }
                else if (grouped) {
                    val suffix = Regex("""(?i)(_page_\d+(?:_image_\d+)?)\.[a-z0-9]+$""")
                        .find(name)?.groupValues?.get(1).orEmpty()
                    saveExport(exported, "$sourceStem$suffix.$extension", subdirectory = sourceStem)
                } else saveExport(exported, "$sourceStem.$extension")
            }
            active.onExportFinished = { success ->
                if (!success && batchError == null) batchError = uiText(R.string.ui_export_failed_try_again)
                batchFinished = true
            }
            active.onFilePickerRequested = onPicker@{ intent, callback ->
                if (editorFileCallback != null) {
                    // The first chooser still owns the pending activity result.
                    callback.onReceiveValue(null)
                    return@onPicker
                }
                editorFileCallback = callback
                try {
                    editorFilePicker.launch(intent)
                } catch (e: android.content.ActivityNotFoundException) {
                    editorFileCallback = null
                    callback.onReceiveValue(null)
                    scope.launch { snackbar.showSnackbar(uiText(com.tools123.epubreader.R.string.label_operation_failed_try_again)) }
                }
            }
            active.onPrintRequested = { printPdf() }
            active.onChanged = { sync() }
            sync()
            if (workbook != null) kotlinx.coroutines.awaitCancellation()
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: com.tools123.epubreader.data.library.CsvPreviewLimitExceeded) {
            val message = uiText(com.tools123.epubreader.R.string.csv_preview_limit)
            error = message
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
        }
        catch (e: Exception) { Log.e("CraftReader", "Validation failed", e); error = e.message ?: uiText(com.tools123.epubreader.R.string.label_file_validation_failed) }
        finally { preview?.let(com.tools123.epubreader.data.library.CsvWorkbookPreview::release) }
    }
    LaunchedEffect(opened, session, readerForeground) {
        val active = session ?: return@LaunchedEffect
        if (!opened || !readerForeground) return@LaunchedEffect
        if (engine != CraftEngine.PDF && !viewRestored) {
            val stored = locations.getString(book.id, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (stored?.optString("identity") == positionIdentity) {
                try { active.command("restoreView", stored) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { Log.w("CraftReader", "Cannot restore document view", e) }
            }
            viewRestored = true
        }
    }
    LaunchedEffect(session, opened) {
        val active = session ?: return@LaunchedEffect
        if (!opened || active.discarded) return@LaunchedEffect
        // Prove the shipped wasm can write Chinese. A build without craft-fonts still succeeds
        // but refuses every Chinese character at write time, so log the run-time chain once per
        // open PDF — a regression shows up in logcat without typing into a text box.
        if (engine == CraftEngine.PDF) try {
            val probe = kotlinx.coroutines.withTimeout(3_000) { active.command("fontProbe") }
            Log.i(
                "CraftReader",
                "PDF font chain: hans=${probe.optJSONArray("hansFaces")}, " +
                    "undrawable=${probe.optString("undrawable", "none")}",
            )
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { Log.w("CraftReader", "Font self-check unavailable", e) }
    }
    LaunchedEffect(session, opened, documentStyle, originalColors, scanNegative) {
        val active = session ?: return@LaunchedEffect
        if (!opened || active.discarded) return@LaunchedEffect
        val colors = readerColors
        try {
            if (engine == CraftEngine.PDF) active.command("theme", JSONObject().put("kind", if (readerDark) "dark" else "light"))
            if (engine == CraftEngine.GRID) {
                // GridCraft's wasm starts in English; the in-tree zh catalog only applies once
                // `app.language.set` runs. The host owns the app locale, so forward it here.
                // Safe to re-send: the engine treats it as a preference and rebuilds fonts on change.
                active.command("language", JSONObject().put("language", active.uiLanguage))
            }
            val background = android.graphics.Color.parseColor(colors.bg)
            active.web.setBackgroundColor(background)
            active.web.evaluateJavascript(
                "document.documentElement.style.backgroundColor='${colors.bg}';document.body.style.backgroundColor='${colors.bg}';",
                null,
            )
            active.command("readingColors", JSONObject()
                .put("mode", if (originalColors) "off" else "custom")
                .put("text", colors.fg)
                .put("background", colors.bg)
                .put("scan_negative", scanNegative)
                .put("only_black", engine == CraftEngine.PDF)
                .put("line_art", true))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { Log.w("CraftReader", "Cannot apply document reading colors", e) }
        paperReady = true
    }
    LaunchedEffect(session, opened, readerForeground, viewRestored, viewInteraction, editing, interactionMode) {
        val active = session ?: return@LaunchedEffect
        if (!opened || !readerForeground || (!editing && (viewInteraction == 0 || !viewRestored))) return@LaunchedEffect
        try {
            // Capture once after input and once after inertial scrolling settles.
            delay(250)
            if (!working) captureView(active)
            delay(900)
            if (!working) captureView(active)
            // Typing in the embedded editor can change the file without a touch event.
            while (editing && (engine == CraftEngine.PDF || interactionMode != "read")) {
                delay(1000)
                if (!working) captureView(active)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { Log.w("CraftReader", "Cannot sample document view", e) }
    }
    var restoredPdf by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, opened, jumpPage, jumpFraction) {
        val active = session ?: return@LaunchedEffect
        if (!opened || engine != CraftEngine.PDF || (restoredPdf && jumpPage == null)) return@LaunchedEffect
        val positions = context.getSharedPreferences("pdf_reading_pages", android.content.Context.MODE_PRIVATE)
        val target = jumpPage ?: positions.getInt(book.id, 0)
        val fraction = if (jumpPage == null) positions.getInt(book.id + ".top", 0) / 256.0 else jumpFraction
        try {
            active.onPdfPage = null
            val result = active.command("goToPage", JSONObject().put("page", target)
                .put("fraction", fraction))
            positions.edit().putInt(book.id, result.optInt("page", target)).putInt(book.id + ".top", (fraction * 256).toInt()).apply()
            active.onPdfPage = { page, top -> positions.edit().putInt(book.id, page).putInt(book.id + ".top", top).apply() }
            restoredPdf = true
            if (jumpPage != null) onJumpConsumed()
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: Exception) { Log.w("CraftReader", "Restore PDF page failed", e) }
    }
    LaunchedEffect(book.id, attempt, opened) {
        if (!opened) {
            delay(20_000)
            slow = true
        }
    }
    LaunchedEffect(opened, parkedDocument, session, error) {
        val active = session
        if (!opened || active == null || active.discarded || error != null) {
            reveal = false
            return@LaunchedEffect
        }
        if (!parkedDocument) delay(200)
        if (!active.discarded && active.error == null) reveal = true
    }
    val shown = reveal && (engine == CraftEngine.PDF || paperReady) && error == null
    val scheme = readerScheme(MaterialTheme.colorScheme, readerColors)
    LaunchedEffect(shown, session, scheme.surface, scheme.onSurface, scheme.surfaceContainerHigh,
        scheme.surfaceContainer, scheme.primary, scheme.onPrimary, scheme.outlineVariant, engine, narrow, interactionMode) {
        val active = session ?: return@LaunchedEffect
        if (active.discarded) return@LaunchedEffect
        val labels = JSONObject()
            .put("toc", context.getString(com.tools123.epubreader.R.string.reader_toc))
            .put("search", context.getString(com.tools123.epubreader.R.string.search_action))
            .put("ai", context.getString(com.tools123.epubreader.R.string.reader_ai_tab))
            .put("aiHistory", context.getString(R.string.ui_chat_history))
            .put("aiNew", context.getString(R.string.ui_new_chat))
            .put("aiPlaceholder", context.getString(R.string.ui_ask_a_question))
            .put("aiNoSessions", context.getString(R.string.ui_no_chat_history_yet))
            .put("aiStopDesc", context.getString(R.string.ui_stop_generating))
            .put("searchHint", context.getString(com.tools123.epubreader.R.string.search_hint))
            .put("noResults", context.getString(com.tools123.epubreader.R.string.search_no_results))
            .put("tocEmpty", context.getString(com.tools123.epubreader.R.string.craft_toc_empty))
            .put("aiReplaced", context.getString(com.tools123.epubreader.R.string.reader_ai_replaced))
            .put("aiLocalUnsupported", context.getString(com.tools123.epubreader.R.string.reader_ai_local_unsupported))
            .put("aiNoModel", context.getString(com.tools123.epubreader.R.string.reader_ai_no_model))
            .put("aiCopy", context.getString(com.tools123.epubreader.R.string.action_copy))
            .put("aiInsert", context.getString(com.tools123.epubreader.R.string.reader_ai_cell))
            .put("aiInserting", context.getString(com.tools123.epubreader.R.string.reader_ai_cell_doing))
            .put("aiInserted", context.getString(com.tools123.epubreader.R.string.reader_ai_cell_done))
            .put("aiOpenCopy", context.getString(com.tools123.epubreader.R.string.reader_ai_open_copy))
        val suggestions = JSONArray()
        val suggestionRes = when (engine) {
            CraftEngine.GRID -> R.array.sheet_reader_prompts
            CraftEngine.DECK -> R.array.slide_reader_prompts
            CraftEngine.PDF -> R.array.pdf_reader_prompts
            CraftEngine.WORD -> if (documentFormat == BookFormat.MARKDOWN) R.array.markdown_reader_prompts else R.array.word_reader_prompts
        }
        context.resources.getStringArray(suggestionRes).forEach { suggestions.put(it) }
        val setup = JSONObject()
            .put("visible", shown && (engine == CraftEngine.PDF || interactionMode == "read"))
            .put("paper", menuColor(scheme.surface))
            .put("ink", menuColor(scheme.onSurface))
            .put("wash", menuColor(scheme.surfaceContainerHigh))
            .put("bubble", menuColor(scheme.surfaceContainer))
            .put("divider", menuColor(scheme.outlineVariant))
            .put("accent", menuColor(scheme.primary))
            .put("onAccent", menuColor(scheme.onPrimary))
            .put("lift", if (!narrow) 16 else if (engine == CraftEngine.DECK) 108 else 58)
            .put("labels", labels)
            .put("suggestions", suggestions)
        active.web.evaluateJavascript("window.craftMenuSetup&&window.craftMenuSetup($setup)", null)
    }
    DisposableEffect(session, lifecycle) {
        val active = session
        var pauseCapture: kotlinx.coroutines.Job? = null
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && active != null && !active.discarded) {
                pauseCapture = scope.launch {
                    try {
                        if (opened && viewRestored && !working) kotlinx.coroutines.withTimeoutOrNull(450) { captureView(active) }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { Log.w("CraftReader", "Cannot save background reading position", e) }
                    if (!active.discarded) active.web.onPause()
                }
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                pauseCapture?.cancel()
                active?.takeUnless { it.discarded }?.web?.onResume()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        active?.takeUnless { it.discarded }?.web?.onResume()
        onDispose {
            pauseCapture?.cancel()
            lifecycle.lifecycle.removeObserver(observer)
            if (active != null) {
                if (!active.discarded) active.web.setOnTouchListener(null)
                CraftSessionCache.release(active)
            }
        }
    }
    // Starred documents live in the shelf's own preference set, so what is starred here shows on
    // the shelf's Favorites page, and its star removes it there.
    val shelfPrefs = remember { context.getSharedPreferences("shelf_ui", android.content.Context.MODE_PRIVATE) }
    var favorite by remember(book.id) { mutableStateOf(book.id in shelfPrefs.getStringSet("favorites", emptySet()).orEmpty()) }
    fun toggleFavorite() {
        val starred = shelfPrefs.getStringSet("favorites", emptySet()).orEmpty()
        val next = if (book.id in starred) starred - book.id else starred + book.id
        shelfPrefs.edit().putStringSet("favorites", next).apply()
        favorite = book.id in next
    }
    // The document itself, as the shelf shares it: the same provider and display name.
    fun shareFile() {
        try {
            require(file.isFile)
            val named = book.title.substringAfterLast('/').substringAfterLast('\\').ifBlank { file.name }.let { title ->
                if (file.extension.isEmpty() || title.endsWith(".${file.extension}", ignoreCase = true)) title else "$title.${file.extension}"
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, named)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = context.contentResolver.getType(uri) ?: "application/octet-stream"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri(file.name, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(send, context.getString(R.string.label_share_file)))
        } catch (e: Exception) {
            Log.w("CraftReader", "Could not share file", e)
            android.widget.Toast.makeText(context, R.string.label_could_not_share_this_file, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    // WordCraft's own pages or the reflowed reading layout (its "web" view) — the phone reads a
    // document as laid out unless someone asks for the reflow.
    var readingLayout by remember(book.id) { mutableStateOf("print") }
    LaunchedEffect(session, opened, readingLayout) {
        val active = session ?: return@LaunchedEffect
        if (!opened || engine != CraftEngine.WORD) return@LaunchedEffect
        try {
            active.command("readingLayout", JSONObject().put("layout", readingLayout))
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: Exception) { Log.w("CraftReader", "Cannot set the reading layout", e) }
    }

    /** The reading menu, the save button and the "more" menu every engine's top bar shares. */
    @Composable
    fun ModeActions(ready: Boolean) {
        val modes = buildList {
            if (engine == CraftEngine.WORD) {
                add("print" to R.string.ui_read_original)
                add("web" to R.string.ui_read_optimized)
            } else add("read" to R.string.label_read)
            add("edit" to R.string.shelf_menu_edit)
            if (engine == CraftEngine.GRID) add("select" to R.string.ui_select)
            else {
                add("single" to R.string.ui_select_single)
                add("multi" to R.string.ui_select_multi)
            }
        }
        fun available(mode: String): Boolean = when (mode) {
            "read", "print", "web" -> true
            "edit" -> canSaveOriginal
            else -> if (engine == CraftEngine.PDF) editing
                else canSaveOriginal || engine == CraftEngine.WORD
        }
        var modeMenuOpen by remember(book.id) { mutableStateOf(false) }
        var moreMenuOpen by remember(book.id) { mutableStateOf(false) }
        // The engines name object selection just "select"; which kind was chosen stays here.
        val current = when (interactionMode) {
            "read" -> if (engine == CraftEngine.WORD) readingLayout else "read"
            "select", "single", "multi" -> if (engine == CraftEngine.GRID) "select" else selectionMode
            else -> interactionMode
        }
        fun modeLabel(mode: Pair<String, Int>): String {
            val label = uiText(mode.second)
            return if (mode.first == "edit" && engine != CraftEngine.PDF) uiText(R.string.craft_edit_beta, label) else label
        }
        fun switchMode(mode: String) {
            if (current == mode || !available(mode)) return
            if (mode == "print" || mode == "web") {
                readingLayout = mode
                if (interactionMode != "read") command("interactionMode", JSONObject().put("mode", "read"))
                return
            }
            if (mode == "single" || mode == "multi") selectionMode = mode
            command("interactionMode", JSONObject().put("mode", mode))
            if (engine == CraftEngine.PDF && mode == "multi") {
                android.widget.Toast.makeText(context, R.string.pdf_multi_select_hint, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        Box {
            TextButton(onClick = { modeMenuOpen = true }, enabled = ready, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.widthIn(min = 56.dp).heightIn(min = 44.dp)) {
                Text(modeLabel(modes.find { it.first == current } ?: modes.first()))
                Icon(painterResource(Tools123Icons.chevronDown), null, Modifier.size(16.dp))
            }
            DropdownMenu(expanded = modeMenuOpen, onDismissRequest = { modeMenuOpen = false }) {
                modes.forEach { entry ->
                    val mode = entry.first
                    DropdownMenuItem(text = { Text(modeLabel(entry)) }, enabled = available(mode), onClick = {
                        modeMenuOpen = false
                        switchMode(mode)
                    })
                }
                if (engine == CraftEngine.PDF && interactionMode == "read") {
                    HorizontalDivider()
                    DropdownMenuItem(text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(uiText(R.string.pdf_margin_view_only), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(uiText(if (trimmed) R.string.pdf_restore_width else R.string.tools_crop_margins))
                        }
                    },
                        enabled = ready, onClick = {
                            modeMenuOpen = false
                            val trim = !trimmed
                            command("readingMargins", JSONObject().put("trim", trim)) { trimmed = trim }
                        })
                    DropdownMenuItem(text = { Text(uiText(R.string.pdf_comfort_reading)) }, enabled = ready,
                        onClick = { modeMenuOpen = false; requestPdfExport("read.epub") })
                }
            }
        }
        if (engine != CraftEngine.PDF && interactionMode == "edit") {
            Tools123IconAction(Tools123Icons.gridView, uiText(R.string.ui_editing_tools), {
                command("openMobileTools") { reply ->
                    if (!reply.optBoolean("handled")) android.widget.Toast.makeText(
                        context, R.string.office_finish_input_before_tools, android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }, enabled = ready)
        }
        if (engine != CraftEngine.PDF && interactionMode == "read" && pdfCanCopy) {
            PdfClipboardAction(uiText(R.string.action_copy), ready) { command("copy") }
        }
        Tools123IconAction(R.drawable.ic_office_save, uiText(R.string.action_save), { saveOriginal() },
            enabled = ready && unsaved && canSaveOriginal)
        Box {
            Tools123IconAction(Tools123Icons.dots, uiText(R.string.reader_more_actions), { moreMenuOpen = true })
            DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                // 自由截屏: the same drag-to-pick capture every reader has.
                DropdownMenuItem(text = { Text(uiText(R.string.shot_free)) }, enabled = ready,
                    onClick = { moreMenuOpen = false; com.tools123.epubreader.ui.shot.FreeShot.start() })
                for ((paper, label) in listOf(
                    PdfPaper.FOLLOW_APP to R.string.pdf_theme_follow_app,
                    PdfPaper.WHITE to R.string.appearance_light,
                    PdfPaper.PAPER to R.string.reader_theme_paper,
                    PdfPaper.DARK to R.string.reader_theme_dark,
                )) {
                    DropdownMenuItem(text = { Text(uiText(label)) }, enabled = !originalColors,
                        trailingIcon = { if (!scanNegative && paper == pdfPaper) Icon(painterResource(Tools123Icons.check), null) },
                        onClick = {
                            moreMenuOpen = false
                            appearance.selectPdfPaper(paper)
                            if (engine == CraftEngine.PDF) appearance.selectPdfScanNegative(false)
                        })
                }
                if (engine == CraftEngine.PDF) {
                    DropdownMenuItem(text = { Text(uiText(R.string.pdf_dark_scan)) }, enabled = !originalColors,
                        trailingIcon = { if (scanNegative) Icon(painterResource(Tools123Icons.check), null) },
                        onClick = { moreMenuOpen = false; appearance.selectPdfScanNegative(true) })
                }
                if (engine == CraftEngine.PDF) DropdownMenuItem(text = { Text(uiText(R.string.ui_file_details)) }, enabled = ready,
                    onClick = { moreMenuOpen = false; command("documentProperties") })
                DropdownMenuItem(text = { Text(uiText(R.string.pdf_print)) }, enabled = ready && !working,
                    onClick = { moreMenuOpen = false; printPdf() })
                DropdownMenuItem(text = { Text(uiText(R.string.label_share_file)) }, enabled = ready,
                    onClick = { moreMenuOpen = false; shareFile() })
                DropdownMenuItem(text = { Text(uiText(if (favorite) R.string.ui_remove_from_favorites else R.string.ui_add_to_favorites)) },
                    onClick = { moreMenuOpen = false; toggleFavorite() })
                if (pdfCanCopy) DropdownMenuItem(text = { Text(uiText(R.string.action_copy)) }, enabled = ready,
                    onClick = { moreMenuOpen = false; command("copy") })
                DropdownMenuItem(text = { Text(uiText(R.string.ui_export_a_copy)) }, enabled = ready,
                    onClick = { moreMenuOpen = false; exportCopy() })
            }
        }
    }

    MaterialTheme(colorScheme = scheme) {
        Tools123Page(topBar = {
            if (readingBarsHidden) {
                androidx.compose.foundation.layout.Spacer(Modifier.statusBarsPadding())
            } else Column {
                Tools123TopBar("", showTitle = false, leadingContent = {
                    Tools123IconAction(Tools123Icons.arrowBack, uiText(com.tools123.epubreader.R.string.action_back), { leave() })
                }, actionContent = {
                    if (engine != CraftEngine.PDF) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            ModeActions(opened && !working)
                        }
                        return@Tools123TopBar
                    }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically) {
                        if (unsaved) PdfClipboardAction(
                            uiText(R.string.action_save),
                            canSaveOriginal && opened && !working,
                        ) { saveOriginal() }
                        if (interactionMode == "select" || interactionMode == "edit") {
                            val canPaste = systemPasteAvailable || (pdfCanPaste && systemClipStamp == session?.pdfObjectClipSystemTimestamp)
                            PdfClipboardAction(uiText(com.tools123.epubreader.R.string.tools_paste), !working && canPaste) { paste() }
                            PdfClipboardAction(uiText(com.tools123.epubreader.R.string.action_copy), !working && pdfCanCopy) { command("copyObject") }
                            PdfClipboardAction(uiText(android.R.string.cut), !working && pdfCanCopy) { command("cutObject") }
                        }
                        if (interactionMode == "read" && pdfCanCopy) {
                            PdfClipboardAction(uiText(com.tools123.epubreader.R.string.action_copy), !working) { command("copy") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (opened && !working) Tools123IconAction(Tools123Icons.search, uiText(R.string.search_action), { command("find") })
                        ModeActions(opened && !working)
                    }
                })

            }
        }) {
            Box(Modifier.fillMaxSize().navigationBarsPadding().then(if (keepPageHeight) Modifier else Modifier.imePadding())) {
                val active = session
                if (active != null && !active.discarded && error == null) key(book.id, attempt) {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { active.web }, update = { view ->
                        view.alpha = if (shown) 1f else 0f
                        view.setOnTouchListener { target, event ->
                            if (!shown) return@setOnTouchListener true
                            cropZoomGesture?.onTouchEvent(event)
                            if (engine == CraftEngine.WORD && interactionMode == "read" && !webMenuOpen && !pdfCanCopy) {
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> { swipeOrigin[0] = event.rawX; swipeOrigin[1] = event.rawY }
                                    MotionEvent.ACTION_POINTER_DOWN -> swipeOrigin[1] = Float.NaN
                                    MotionEvent.ACTION_MOVE -> {
                                        val dy = event.rawY - swipeOrigin[1]
                                        if (kotlin.math.abs(dy) > 24 * density.density && kotlin.math.abs(dy) > kotlin.math.abs(event.rawX - swipeOrigin[0])) {
                                            wordBarVisible = dy > 0
                                            swipeOrigin[0] = event.rawX
                                            swipeOrigin[1] = event.rawY
                                        }
                                    }
                                }
                            }
                            if (engine != CraftEngine.PDF) active.trackOfficeTouch(event)
                            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) viewInteraction++
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) target.requestFocus()
                            false
                        }
                    })
                }
                if (engine == CraftEngine.WORD && interactionMode == "read" && shown && wordBarVisible && !webMenuOpen) {
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Row(Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            Tools123IconAction(Tools123Icons.listView, uiText(R.string.reader_toc), { active?.web?.evaluateJavascript("window.craftMenuTab('toc')", null) })
                            Tools123IconAction(Tools123Icons.sparkle, "AI", { active?.web?.evaluateJavascript("window.craftMenuTab('ai')", null) })
                            Tools123IconAction(Tools123Icons.search, uiText(R.string.search_action), { active?.web?.evaluateJavascript("window.craftMenuTab('search')", null) })
                        }
                    }
                }
                if (!shown) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (error == null) CircularProgressIndicator()
                        Text(
                            error ?: if (slow) uiText(com.tools123.epubreader.R.string.label_still_loading_complex_files_can_take_longer) else if (validated) uiText(com.tools123.epubreader.R.string.ui_loading_file) else uiText(com.tools123.epubreader.R.string.ui_checking_file),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        if (error != null) Row {
                            TextButton(onClick = onBack) { Text(uiText(com.tools123.epubreader.R.string.action_back)) }
                            TextButton(onClick = { attempt++ }) { Text(uiText(com.tools123.epubreader.R.string.action_retry)) }
                        }
                    }
                }
                legacyCopy?.let { (action, copy) ->
                    AlertDialog(onDismissRequest = { legacyCopy = null },
                        title = { Text(stringResource(R.string.pdf_previous_export)) },
                        text = { Text(copy.filePath) },
                        confirmButton = { TextButton(onClick = {
                            legacyCopy = null
                            scope.launch {
                                if (container?.conversions?.confirmLegacyCopy(book, copy) == true) requestPdfExport(action)
                                else exportPrompt = action
                            }
                        }) { Text(stringResource(R.string.ui_open_file)) } },
                        dismissButton = { TextButton(onClick = { legacyCopy = null; exportPrompt = action }) {
                            Text(stringResource(R.string.action_continue))
                        } })
                }
                exportPrompt?.let { prompt ->
                    val comparison = prompt == "read.epub"
                    val scanQuestion = comparison || prompt == "export.epub"
                    if (scanQuestion) AlertDialog(onDismissRequest = { exportPrompt = null },
                        title = { Text(stringResource(R.string.pdf_export_scan_question)) },
                        text = { Text(stringResource(R.string.pdf_export_scan_note) + "\n\n" + stringResource(R.string.ocr_layout_hint)) },
                        confirmButton = { TextButton(onClick = { startPdfExport(true, true, comparison = comparison) }) { Text(stringResource(R.string.pdf_export_scan)) } },
                        dismissButton = { TextButton(onClick = { startPdfExport(true, false, comparison = comparison) }) { Text(stringResource(R.string.pdf_export_text)) } })
                    else AlertDialog(onDismissRequest = { exportPrompt = null },
                        title = { Text(stringResource(R.string.tools_pdf_chinese_ocr)) },
                        text = { Text(stringResource(R.string.ocr_layout_hint)) },
                        confirmButton = { TextButton(onClick = { startPdfExport(false, true) }) { Text(stringResource(R.string.pdf_export_local)) } },
                        dismissButton = { TextButton(onClick = { exportPrompt = null }) { Text(stringResource(R.string.action_cancel)) } })
                }
                ocrProgress?.let { progress ->
                    com.tools123.epubreader.ui.tools.PdfOcrProgressDialog(progress, ocrPreview) { ocrJob?.cancel() }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }
        session?.let { active ->
            active.passwordRequest?.let { request ->
                key(request) {
                    var password by remember { mutableStateOf("") }
                    val cancel = { active.answerPassword(null); onBack() }
                    AlertDialog(
                        onDismissRequest = cancel,
                        title = { Text(uiText(com.tools123.epubreader.R.string.tools_pdf_password)) },
                        text = {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                singleLine = true,
                                isError = active.passwordRetry,
                                supportingText = if (active.passwordRetry) {
                                    { Text(uiText(com.tools123.epubreader.R.string.tools_pdf_bad_password)) }
                                } else null,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                                ),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                    onDone = { if (password.isNotEmpty()) active.answerPassword(password) },
                                ),
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { active.answerPassword(password) }, enabled = password.isNotEmpty()) {
                                Text(uiText(com.tools123.epubreader.R.string.action_ok))
                            }
                        },
                        dismissButton = { TextButton(onClick = cancel) { Text(uiText(com.tools123.epubreader.R.string.action_cancel)) } },
                    )
                }
            }
        }
        outgoing?.takeUnless { choosingExportFolder }?.let { copy ->
            Tools123Dialog(
                onDismiss = { outgoing = null; copy.delete() },
                title = uiText(com.tools123.epubreader.R.string.ui_export_a_copy),
                message = proposedName,
                confirmLabel = Environment.DIRECTORY_DOWNLOADS,
                onConfirm = { outgoing = null; saveExport(copy, proposedName) },
                dismissLabel = uiText(com.tools123.epubreader.R.string.tools_image_pdf_pick_folder),
                onDialogDismiss = { choosingExportFolder = true; pickExportFolder.launch(null) },
            )
        }
        exportFailure?.let { message ->
            Tools123Dialog(onDismiss = { exportFailure = null }, title = message,
                confirmLabel = uiText(com.tools123.epubreader.R.string.action_ok), onConfirm = { exportFailure = null })
        }
        if (batchFinished) {
            val dismiss = { batchFinished = false; batchError = null; batchFiles.clear() }
            Tools123Dialog(onDismiss = dismiss, title = batchError ?: uiText(R.string.ui_exported),
                confirmLabel = uiText(R.string.action_ok), onConfirm = dismiss) {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(batchFiles.size) { index ->
                        val output = batchFiles[index]
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(output.location, style = MaterialTheme.typography.bodyMedium)
                            if (output.name.endsWith(".pdf", ignoreCase = true) && container != null && readerActivity != null) {
                                TextButton(onClick = {
                                    scope.launch {
                                        try {
                                            val result = container.importer.importFromUri(output.uri, output.name)
                                            ComparisonReaderActivity.open(readerActivity, result.book.id, output.name)
                                        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                                        catch (e: Exception) { android.widget.Toast.makeText(context, R.string.craft_read_failed, android.widget.Toast.LENGTH_LONG).show() }
                                    }
                                }) { Text(uiText(R.string.ui_open_file)) }
                            }
                        }
                    }
                }
            }
        }
        exportedLocation?.let { location ->
            Tools123Dialog(
                onDismiss = { exportedLocation = null },
                title = uiText(com.tools123.epubreader.R.string.ui_exported),
                message = location,
                confirmLabel = uiText(com.tools123.epubreader.R.string.action_ok),
                onConfirm = { exportedLocation = null },
            )
        }
        if (confirmLeave) androidx.compose.ui.window.Dialog(onDismissRequest = { if (!working) confirmLeave = false }) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(uiText(R.string.label_leave_the_edited_document), style = MaterialTheme.typography.headlineSmall)
                    Text(uiText(R.string.label_save_your_changes_to_this_file_or_export_a_copy_before))
                    Button(modifier = Modifier.fillMaxWidth(), enabled = opened && !working, onClick = {
                        if (canSaveOriginal) saveOriginal(leaveAfterSave = true) else {
                            confirmLeave = false
                            exportCopy()
                        }
                    }) { Text(uiText(if (canSaveOriginal) R.string.craft_save_exit else R.string.ui_export_a_copy)) }
                    TextButton(modifier = Modifier.fillMaxWidth(), enabled = !working, onClick = { confirmLeave = false }) {
                        Text(uiText(R.string.ui_keep_viewing))
                    }
                    TextButton(modifier = Modifier.fillMaxWidth(), enabled = !working, onClick = {
                        confirmLeave = false
                        session?.destroy()
                        onBack()
                    }) { Text(uiText(R.string.craft_discard_exit)) }
                }
            }
        }
    }
}

/** The page's paper and ink spread over the Material roles a bar, a sheet or a dialog reads. */
private fun readerScheme(base: androidx.compose.material3.ColorScheme, colors: ResolvedColors): androidx.compose.material3.ColorScheme {
    val paper = Color(android.graphics.Color.parseColor(colors.bg))
    val ink = Color(android.graphics.Color.parseColor(colors.fg))
    val wash = Color(android.graphics.Color.parseColor(colors.trBg))
    val link = Color(android.graphics.Color.parseColor(colors.link))
    return base.copy(
        primary = link,
        onPrimary = paper,
        primaryContainer = wash,
        onPrimaryContainer = ink,
        secondary = link,
        onSecondary = paper,
        secondaryContainer = wash,
        onSecondaryContainer = ink,
        tertiary = link,
        onTertiary = paper,
        tertiaryContainer = wash,
        onTertiaryContainer = ink,
        background = paper,
        onBackground = ink,
        surface = paper,
        onSurface = ink,
        surfaceVariant = wash,
        onSurfaceVariant = ink,
        surfaceTint = paper,
        surfaceContainerLowest = paper,
        surfaceContainerLow = paper,
        surfaceContainer = wash,
        surfaceContainerHigh = wash,
        surfaceContainerHighest = wash,
        inverseSurface = ink,
        inverseOnSurface = paper,
        inversePrimary = paper,
        outline = lerp(paper, ink, .35f),
        outlineVariant = lerp(paper, ink, .18f),
    )
}

private fun menuColor(color: androidx.compose.ui.graphics.Color) = "#%06X".format(0xFFFFFF and color.toArgb())

private fun exportLocation(context: Context, uri: Uri, fallbackName: String, directory: String? = null): String {
    val resolver = context.contentResolver
    fun column(target: Uri, key: String): String? = runCatching {
        resolver.query(target, arrayOf(key), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    val name = column(uri, OpenableColumns.DISPLAY_NAME) ?: fallbackName
    if (directory != null) {
        val folder = column(uri, MediaStore.MediaColumns.RELATIVE_PATH) ?: directory
        return "${folder.trimEnd('/')}/$name"
    }
    val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
    if (uri.authority == "com.android.externalstorage.documents" && id != null && ':' in id) {
        val volumeId = id.substringBefore(':')
        val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
        val volume = storage.storageVolumes.firstOrNull {
            if (volumeId == "primary") it.isPrimary else volumeId.equals(it.uuid, ignoreCase = true)
        }
        return "${volume?.getDescription(context) ?: volumeId}/${id.substringAfter(':')}"
    }
    if (uri.authority == "com.android.providers.downloads.documents" && id?.startsWith("raw:") == true) {
        return id.removePrefix("raw:")
    }
    // Some Downloads providers return opaque numeric IDs even for a local file.
    val localPath = runCatching {
        resolver.openFileDescriptor(uri, "r")?.use { android.system.Os.readlink("/proc/self/fd/${it.fd}") }
    }.getOrNull()
    if (localPath != null && (localPath.startsWith("/storage/") || localPath.startsWith("/mnt/user/"))) {
        return localPath
    }
    val media = runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
    media?.let { column(it, MediaStore.MediaColumns.RELATIVE_PATH) }?.let {
        return "${it.trimEnd('/')}/$name"
    }
    // Document IDs can be opaque (especially in cloud storage). Ask the provider for folder names.
    val provider = uri.authority?.let { context.packageManager.resolveContentProvider(it, 0) }
    val label = provider?.loadLabel(context.packageManager)?.toString() ?: uri.authority
    val parents = runCatching { DocumentsContract.findDocumentPath(resolver, uri)?.path }
        .getOrNull().orEmpty().dropLast(1).mapNotNull { parent ->
            column(DocumentsContract.buildDocumentUri(uri.authority, parent), OpenableColumns.DISPLAY_NAME)
        }
    return (listOfNotNull(label) + parents + name).joinToString(" / ")
}

private data class PublishedCraftFile(val name: String, val location: String, val uri: Uri)

@Synchronized
private fun saveCraftExport(context: Context, rawName: String, source: File, tree: Uri?, subdirectory: String?): PublishedCraftFile {
    val ext = rawName.substringAfterLast('.', "").lowercase()
    val mime = when (ext) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "tif", "tiff" -> "image/tiff"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "csv" -> "text/csv"
        "doc" -> "application/msword"
        "html", "htm" -> "text/html"
        "rtf" -> "application/rtf"
        "svg" -> "image/svg+xml"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "application/octet-stream"
    }
    val resolver = context.contentResolver
    val folder = tree?.let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) }
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val child = subdirectory?.let {
        // Reuse the filename sanitizer, also reserve space for MediaStore path handling.
        craftExportNames("$it.png").first().removeSuffix(".png").trim().trim('.').ifBlank { "export" }
    }
    val relative = listOfNotNull(Environment.DIRECTORY_DOWNLOADS, child).joinToString("/")
    val outputDirectory = child?.let { File(downloads, it) } ?: downloads
    val existing = if (tree == null) outputDirectory.list().orEmpty().toList() else {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.query(children, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    }
    val occupied = existing.mapTo(HashSet()) { it.lowercase() }
    for (name in craftExportNames(rawName)) {
        if (name.lowercase() in occupied) continue
        val uri = if (folder != null) DocumentsContract.createDocument(resolver, folder, mime, name) else {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } ?: error("Cannot create export")
        var keep = false
        try {
            fun actualName() = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                check(it.moveToFirst())
                it.getString(0)
            } ?: error("Cannot verify export name")
            if (actualName() != name) continue
            requireNotNull(resolver.openOutputStream(uri)).use { output -> source.inputStream().use { it.copyTo(output) } }
            if (folder == null) {
                check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
                if (actualName() != name) continue
            }
            keep = true
            val location = if (child != null) relative else exportLocation(context, uri, name, if (folder == null) relative else null)
            return PublishedCraftFile(name, location, uri)
        } finally {
            if (!keep) {
                if (folder != null) DocumentsContract.deleteDocument(resolver, uri) else resolver.delete(uri, null, null)
            }
        }
    }
    throw ExportNamesExhausted()

}


@Composable
private fun PdfClipboardAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.widthIn(min = 36.dp).heightIn(min = 44.dp)
        .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}
