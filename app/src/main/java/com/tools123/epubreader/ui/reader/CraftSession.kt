package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.R
import android.annotation.SuppressLint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.*
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.tools123.epubreader.net.OnlineAiClient
import com.tools123.epubreader.net.OnlineAiSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

/**
 * The bytes an engine reply carries.
 *
 * A saved document is one base64 string that can be tens of megabytes. CraftSession streams such
 * replies straight to a temporary file: building a JSONObject from the whole JSON used to leave
 * four large copies in the heap (StringBuilder, toString, JSONObject, getString) and then a
 * single `Base64.decode` of the entire file OOM'd on save. Small replies still carry `base64`
 * inline, so both shapes are handled here, in one place.
 */
fun JSONObject.replyBytes(): ByteArray {
    val path = optString("__replyFile").orEmpty()
    if (path.isNotEmpty()) {
        val file = File(path)
        try {
            return file.readBytes()
        } finally {
            file.delete()
        }
    }
    return android.util.Base64.decode(getString("base64"), android.util.Base64.DEFAULT)
}

/** Consume a file reply without allocating the entire saved document in the Java heap. */
internal fun <T> JSONObject.withReplyInput(block: (java.io.InputStream) -> T): T {
    val path = optString("__replyFile").orEmpty()
    if (path.isNotEmpty()) {
        val file = File(path)
        try { return file.inputStream().buffered().use(block) }
        finally { file.delete() }
    }
    return replyBytes().inputStream().use(block)
}

/** Main-thread engine pool. Cached sessions own application context only. */
internal object CraftSessionCache {
    private val handler = Handler(Looper.getMainLooper())
    private val cached = linkedMapOf<CraftEngine, CraftSession>()
    private var inUse: CraftSession? = null
    private var intended = emptySet<CraftEngine>()
    private var background = false
    private var pressureBlocked = false
    private var multi = false
    var revision by mutableIntStateOf(0)
        private set
    private val expiry = Runnable { clearIdle() }
    private var registered = false

    fun initialize(application: android.app.Application) {
        if (registered) return
        registered = true
        application.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: android.app.Activity) {
                if (started++ == 0) {
                    background = false
                    pressureBlocked = false
                    Log.i("CraftReader", "POOL foreground: reevaluate memory")
                    revision++
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0 && !activity.isChangingConfigurations) {
                    background = true
                    multi = false
                    intended = emptySet()
                    clearIdle()
                    inUse?.web?.onPause()
                    Log.i("CraftReader", "POOL background: released idle engines; retained active=${inUse != null}")
                    revision++
                }
            }
            override fun onActivityCreated(a: android.app.Activity, state: android.os.Bundle?) = Unit
            override fun onActivityResumed(a: android.app.Activity) = Unit
            override fun onActivityPaused(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
        application.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() { handler.post { memoryPressure() } }
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                    handler.post { memoryPressure() }
                }
            }
        })
    }

    private fun memoryPressure() {
        pressureBlocked = true
        multi = false
        intended = emptySet()
        clearIdle()
        Log.i("CraftReader", "POOL memory pressure: evicted idle engines; prewarm suspended")
        revision++
    }

    private fun enoughMemory(context: Context): Boolean {
        val manager = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val resident = cached.size + if (inUse != null) 1 else 0
        val allowed = CraftMemoryPolicy.canKeepFour(info.availMem, info.totalMem, info.threshold,
            info.lowMemory, manager.isLowRamDevice, android.os.Process.is64Bit(), resident)
        Log.i("CraftReader", "POOL budget availableMiB=${info.availMem / 1048576} reserveMiB=${CraftMemoryPolicy.reserve(info.totalMem, info.threshold) / 1048576} resident=$resident allowFour=$allowed")
        return allowed
    }

    fun configure(context: Context, engine: CraftEngine?, allFiles: Boolean): List<CraftEngine> {
        if (background || inUse != null) return emptyList()
        multi = allFiles && !pressureBlocked && enoughMemory(context)
        intended = if (multi) CraftEngine.entries.toSet() else setOfNotNull(engine)
        if (!multi) {
            val keep = engine ?: cached.keys.lastOrNull()
            cached.keys.toList().filter { it != keep }.forEach { cached.remove(it)?.destroy() }
        }
        handler.removeCallbacks(expiry)
        if (intended.isEmpty() && cached.isNotEmpty()) handler.postDelayed(expiry, 90_000)
        if (pressureBlocked) return emptyList()
        return if (multi) listOf(CraftEngine.PDF, CraftEngine.WORD, CraftEngine.GRID, CraftEngine.DECK) else listOfNotNull(engine)
    }

    fun prepare(context: Context, engine: CraftEngine): CraftSession? {
        if (background || inUse != null || pressureBlocked || engine !in intended) return null
        if (multi && !enoughMemory(context)) {
            memoryPressure()
            return null
        }
        val lang = craftUiLanguageTag(context)
        cached[engine]?.let {
            if (it.error == null && !it.discarded && it.uiLanguage == lang) return it
            cached.remove(engine); it.destroy()
        }
        return CraftSession(context.applicationContext, null, "", engine, lang).also { cached[engine] = it }
    }

    fun take(context: Context, file: File, identity: String, engine: CraftEngine, displayName: String = file.name): CraftSession {
        handler.removeCallbacks(expiry)
        val lang = craftUiLanguageTag(context)
        val previous = cached.remove(engine)
        if (!multi) clearIdle()
        val active = if (previous != null && previous.error == null && !previous.discarded && previous.uiLanguage == lang && (!previous.loaded || previous.identity == identity)) {
            (previous.web.parent as? ViewGroup)?.removeView(previous.web)
            previous.open(file, identity, displayName)
            previous
        } else {
            previous?.destroy()
            CraftSession(context.applicationContext, file, identity, engine, lang, displayName)
        }
        inUse = active
        revision++
        return active
    }

    fun forgetFailed(session: CraftSession) {
        if (cached[session.engine] === session) cached.remove(session.engine)
        if (inUse === session) inUse = null
    }

    fun park(session: CraftSession) {
        if (cached[session.engine] === session && !session.discarded) session.web.onPause()
    }

    fun release(session: CraftSession) {
        if (inUse !== session) { session.destroy(); return }
        inUse = null
        session.onPdfPage = null
        session.onChanged = null
        session.onPrintRequested = null
        session.onPdfExportRequested = null
        session.onSaveRequested = null
        session.onFileExported = null
        session.onExportFinished = null
        session.onFilePickerRequested = null
        session.endOfficeTouch()
        session.onSelectionStarted = null
        session.onPdfPaste = null
        session.onMenu = null
        session.onMenuStateChange = null
        (session.web.parent as? ViewGroup)?.removeView(session.web)
        session.web.onPause()
        Log.i("CraftReader", "CACHE release ${session.engine} loaded=${session.loaded}")
        if (background || session.discarded || !session.loaded || session.error != null || session.passwordProtected || pressureBlocked) session.destroy()
        else {
            if (!multi) clearIdle()
            cached.put(session.engine, session)?.takeIf { it !== session }?.destroy()
            if (session.engine !in intended) handler.postDelayed(expiry, 90_000)
        }
        revision++
    }

    private fun clearIdle() {
        handler.removeCallbacks(expiry)
        cached.values.toList().forEach { it.destroy() }
        cached.clear()
    }

    fun releaseIdleForTools() { clearIdle() }
}

@SuppressLint("SetJavaScriptEnabled")
internal class CraftSession(context: Context, file: File?, var identity: String, val engine: CraftEngine, val uiLanguage: String = craftUiLanguageTag(context), displayName: String? = file?.name) {
    var discarded by androidx.compose.runtime.mutableStateOf(false)
        private set
    var ready = false
        private set
    var loaded = false
        private set
    var error: String? = null
        private set
    var passwordProtected = false
        private set
    var passwordRequest by androidx.compose.runtime.mutableStateOf<JsPromptResult?>(null)
        private set
    var passwordRetry = false
        private set

    fun answerPassword(value: String?) {
        val pending = passwordRequest ?: return
        passwordRequest = null
        if (value == null) pending.cancel() else pending.confirm(value)
    }

    var onPrintRequested: (() -> Unit)? = null
    var onChanged: (() -> Unit)? = null
    var onPdfPage: ((Int, Int) -> Unit)? = null
    var onPdfExportRequested: ((String) -> Unit)? = null
    var onSaveRequested: ((Boolean) -> Unit)? = null
    var onFileExported: ((String, File, Boolean, Boolean, Long) -> Unit)? = null
    var onExportFinished: ((Boolean) -> Unit)? = null
    var onFilePickerRequested: ((android.content.Intent, android.webkit.ValueCallback<Array<android.net.Uri>>) -> Unit)? = null
    var onSelectionStarted: (() -> Unit)? = null
    var onMenu: ((JSONObject) -> Unit)? = null
    var onMenuStateChange: ((Boolean) -> Unit)? = null
    private var started = SystemClock.elapsedRealtime()
    private var destroyed = false
    private var hostLoaded = false
    private var pendingOpen: (() -> Unit)? = null
    private val requests = mutableMapOf<String, CompletableDeferred<JSONObject>>()
    private val packets = mutableMapOf<String, StringBuilder>()
    private val aiPackets = mutableMapOf<String, StringBuilder>()
    private val filePackets = mutableMapOf<String, StringBuilder>()
    private val fileNames = mutableMapOf<String, String>()
    private val aiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private val inputs = java.util.concurrent.ConcurrentHashMap<String, File>()
    private val instance = java.util.UUID.randomUUID().toString().take(8)
    @Volatile private var document = java.util.UUID.randomUUID().toString() to file
    var onPdfPaste: ((android.view.inputmethod.InputContentInfo?, Boolean) -> Boolean)? = null
    private val pasteImages = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    var pdfObjectClipSystemTimestamp: Long? = null
    var pdfCanPasteObject = false
    var officeCanCopySelection = false
        private set
    // Web editors can mark the file clean when they post Save, before Android writes it.
    var savePending = false
    private var fingerDown = false
    private var fingerX = 0f
    private var fingerY = 0f
    private var magnifier: android.widget.Magnifier? = null

    fun trackOfficeTouch(event: android.view.MotionEvent) {
        fingerX = event.x
        fingerY = event.y
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> fingerDown = true
            android.view.MotionEvent.ACTION_MOVE -> magnifier?.show(fingerX, fingerY)
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL,
            android.view.MotionEvent.ACTION_POINTER_DOWN -> endOfficeTouch()
        }
    }

    fun endOfficeTouch() {
        fingerDown = false
        magnifier?.dismiss()
        magnifier = null
    }

    var pdfCanCopySelection = false
        private set
    var interactionMode = "read"
        private set
    var readingBarsHidden = false
        private set
    private var engineEditing = false
    private var menuEditing = false
    // Selection gestures do not focus a text field, but an object's properties may open one.
    private val textEditing get() = menuEditing || (engineEditing && (engine == CraftEngine.PDF || interactionMode != "read"))
    val web: WebView = object : WebView(context) {
        override fun onCheckIsTextEditor() = textEditing && super.onCheckIsTextEditor()
        override fun onCreateInputConnection(attrs: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection? {
            val base = if (textEditing) super.onCreateInputConnection(attrs) else null
            if (base == null || engine != CraftEngine.PDF) return base
            attrs.contentMimeTypes = (attrs.contentMimeTypes.orEmpty().toList() + "image/*").distinct().toTypedArray()
            return object : android.view.inputmethod.InputConnectionWrapper(base, false) {
                override fun performContextMenuAction(id: Int): Boolean {
                    if (id == android.R.id.paste && interactionMode == "edit" && !menuEditing && onPdfPaste?.invoke(null, false) == true) return true
                    return super.performContextMenuAction(id)
                }
                override fun commitContent(info: android.view.inputmethod.InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean {
                    if (interactionMode == "edit" && !menuEditing && info.description.hasMimeType("image/*")) {
                        val needsGrant = (flags and android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0
                        if (onPdfPaste?.invoke(info, needsGrant) == true) return true
                    }
                    return super.commitContent(info, flags, opts)
                }
            }
        }
    }

    init {
        Log.i("CraftReader", "CACHE create instance=$instance engine=$engine prewarm=${file == null}")
        val token = document.first
        val documentFonts = PdfUiFonts(context)
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/document-fonts/", WebViewAssetLoader.PathHandler(documentFonts::serve))
            .addPathHandler("/assets/craft/pdfcraft/engine/models/", WebViewAssetLoader.PathHandler { name ->
                if (name != "text-detection.onnx" && name != "text-recognition.onnx") return@PathHandler null
                try {
                    val model = com.tools123.epubreader.data.ocr.DownloadedOcrModels.get(context, name)
                    WebResourceResponse("application/octet-stream", null, model.inputStream())
                } catch (e: java.io.IOException) {
                    Log.w("CraftReader", "OCR model unavailable: $name")
                    WebResourceResponse("text/plain", "UTF-8", 503, "Model unavailable", emptyMap(), null)
                }
            })
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .addPathHandler("/paste-image/", WebViewAssetLoader.PathHandler { token ->
                pasteImages.remove(token)?.let { WebResourceResponse("application/octet-stream", null, ByteArrayInputStream(it))
                    .apply { responseHeaders = mapOf("Cache-Control" to "no-store") } } ?: blocked()
            })
            .addPathHandler("/input/", WebViewAssetLoader.PathHandler { path ->
                try { inputs[path]?.let { WebResourceResponse("application/octet-stream", null, it.inputStream()) } ?: blocked() }
                catch (e: Exception) { Log.e("CraftReader", "Tool input failed", e); blocked() }
            })
            .addPathHandler("/document/", WebViewAssetLoader.PathHandler { path ->
                val current = document
                val source = current.second ?: return@PathHandler blocked()
                if (path != "${current.first}.${source.extension}") return@PathHandler blocked()
                try {
                    val format = com.tools123.epubreader.data.document.BookFormats.fromFileName(source.name)
                    val stream = if (format == com.tools123.epubreader.data.document.BookFormat.MARKDOWN) {
                        require(source.length() <= 12L * 1024 * 1024)
                        com.tools123.epubreader.data.document.SourceTextCodec.decode(source.readBytes()).byteInputStream()
                    } else source.inputStream()
                    WebResourceResponse(engine.mimeFor(format), null, stream)
                        .apply { responseHeaders = mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff") }
                } catch (e: Exception) { Log.e("CraftReader", "Read failed", e); blocked() }
            }).build()
        web.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { view, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) view.requestFocus()
                false
            }
            // Required for CSS percentage heights; otherwise AndroidView can produce a 0-height iframe.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WebView.setWebContentsDebuggingEnabled(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.mediaPlaybackRequiresUserGesture = true
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(this, "CraftNative", setOf("https://${WebViewAssetLoader.DEFAULT_DOMAIN}")) { _, message, _, mainFrame, _ ->
                    if (mainFrame && !destroyed) receive(message.data ?: "")
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    hostLoaded = true
                    pendingOpen?.invoke()
                    pendingOpen = null
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                    if (request.url.scheme == "https" && request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN)
                        assets.shouldInterceptRequest(request.url) ?: blocked() else blocked()
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    // Only what the document cannot be shown without is fatal. A model or a font
                    // that does not arrive leaves one feature unable to run, and the engine says
                    // so itself; failing the whole session over it told every scanned PDF that
                    // its file could not be read when the OCR models were missing.
                    val path = request.url?.path.orEmpty()
                    val vital = request.isForMainFrame || path.contains("/document/") ||
                        path.endsWith("/index.html") || path.contains("-web-") ||
                        path.endsWith("host.js") || path.endsWith("locale.js") ||
                        path.contains("shared-fonts.js")
                    if (!vital) {
                        Log.w("CraftReader", "Optional resource failed: ${request.url}: ${error.description}")
                        return
                    }
                    fail("Resource failed: ${request.url}: ${error.description}")
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    engineStopped("Web renderer exited; crash=${detail.didCrash()}", rendererGone = true)
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean {
                    val source = Uri.parse(url)
                    // WebView versions may supply just the initiating origin for a JS dialog.
                    val bundledOrigin = source.scheme == "https" && source.authority == WebViewAssetLoader.DEFAULT_DOMAIN
                    val engineFrame = source.path.isNullOrEmpty() || source.path == "/" || source.path == "/assets/craft/pdfcraft/engine/index.html"
                    if (!bundledOrigin || !engineFrame || engine != CraftEngine.PDF || destroyed) {
                        result.cancel()
                        return true
                    }
                    if (message == "pdfcraft.password") {
                        answerPassword(null)
                        passwordProtected = true
                        passwordRetry = defaultValue == "retry"
                        passwordRequest = result
                    } else if (message == "pdfcraft.selectionStarted" && view.hasWindowFocus()) {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE)
                        result.confirm("")
                    } else if (message == "pdfcraft.clipboard.markObjects" && view.hasWindowFocus()) {
                        pdfObjectClipSystemTimestamp = context.getSystemService(android.content.ClipboardManager::class.java)
                            .primaryClipDescription?.timestamp ?: 0L
                        result.confirm("ok")
                    } else if (message.startsWith("pdfcraft.clipboard.") && view.hasWindowFocus()) {
                        ioScope.launch {
                            val reply = runCatching {
                                PdfSystemClipboard.request(context, message.substringAfter("pdfcraft.clipboard."), defaultValue.orEmpty())
                            }.getOrNull()
                            handler.post {
                                if (!destroyed && reply != null) result.confirm(reply) else result.cancel()
                            }
                        }
                    } else result.cancel()
                    return true
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    callback: android.webkit.ValueCallback<Array<android.net.Uri>>,
                    params: FileChooserParams,
                ): Boolean {
                    val picker = onFilePickerRequested ?: return false
                    val intent = params.createIntent()
                    val mimeMap = android.webkit.MimeTypeMap.getSingleton()
                    val types = params.acceptTypes.flatMap { it.split(',') }.map { raw ->
                        val type = raw.trim().lowercase()
                        if (type.startsWith('.')) mimeMap.getMimeTypeFromExtension(type.drop(1)).orEmpty() else type
                    }.distinct()
                    if (types.isNotEmpty() && types.all { it.startsWith("image/") }) {
                        intent.type = "image/*"
                        if ("image/*" !in types) intent.putExtra(android.content.Intent.EXTRA_MIME_TYPES, types.toTypedArray())
                    }
                    picker(intent, callback)
                    return true
                }
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (destroyed) return true
                    if (engine == CraftEngine.PDF && message.message().contains("EPUB_PDF_PAGE ")) {
                        val parts = message.message().substringAfter("EPUB_PDF_PAGE ").trim().split(' ')
                        val page = parts.firstOrNull()?.toIntOrNull()
                        val fraction = parts.getOrNull(1)?.toIntOrNull()
                        if (page != null && fraction != null) onPdfPage?.invoke(page, fraction)
                    }
                    if (message.message().contains("EPUB_CRAFT_SELECTION true")) onSelectionStarted?.invoke()
                    Log.d("CraftReader", "${message.messageLevel()}: ${message.message()}")
                    if (message.message().contains("EPUB_CRAFT_READY") || message.message().contains("EPUB_GRID_READY")) ready = true
                    if (message.message().contains("EPUB_GRID_LOADED") || message.message().contains("EPUB_CRAFT_LOADED")) {
                        loaded = true
                        Log.i("CraftReader", "PERF instance=$instance document ready=${SystemClock.elapsedRealtime() - started}ms")
                        onChanged?.invoke()
                    }
                    if (message.message().contains("EPUB_GRID_FAILED") || message.message().contains("EPUB_CRAFT_FAILED")) fail(message.message())
                    if (message.message().contains("panicked at") || message.message().contains("RuntimeError: unreachable")) engineStopped(message.message(), rendererGone = false)
                    return true
                }
            }
            setDownloadListener { _, _, _, _, _ -> Log.w("CraftReader", "Download disabled in reader") }
            val documentQuery = if (file != null) "&document=${Uri.encode("/document/$token.${file.extension}")}&name=${Uri.encode(displayName ?: file.name)}" else ""
            loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/craft/host.html?engine=${engine.asset}&lang=${Uri.encode(uiLanguage)}$documentQuery")
        }
    }

    fun input(file: File): String {
        require(file.isFile && file.length() in 1..64L * 1024 * 1024) { "工具输入文件须为 64 MB 以内" }
        inputs.entries.firstOrNull { it.value == file }?.let { return "/input/${it.key}" }
        val token = java.util.UUID.randomUUID().toString()
        inputs[token] = file
        return "/input/$token"
    }

    suspend fun paste(items: List<PdfSystemClipboard.Payload>): JSONObject {
        require(items.isNotEmpty())
        val tokens = mutableListOf<String>()
        try {
            val entries = items.map { item ->
                when (item) {
                    is PdfSystemClipboard.Payload.Text -> JSONObject().put("text", item.value)
                    is PdfSystemClipboard.Payload.Picture -> {
                        val token = java.util.UUID.randomUUID().toString()
                        tokens.add(token)
                        pasteImages[token] = item.bytes
                        JSONObject().put("url", "/paste-image/$token")
                    }
                }
            }
            // In selection mode paste external text as a selected page object. In the
            // text editor a single text item belongs at the current insertion point.
            val single = entries.singleOrNull()?.takeUnless { interactionMode == "select" && it.has("text") }
            val params = single?.let { it.put("kind", if (it.has("url")) "image" else "text") }
                ?: JSONObject().put("kind", "items").put("items", org.json.JSONArray(entries))
            return command("pasteSystem", params)
        } finally { tokens.forEach { pasteImages.remove(it) } }
    }

    suspend fun command(action: String, params: JSONObject = JSONObject()): JSONObject {
        check(!discarded && error == null) { "引擎不可用，请重新打开文件" }
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) { "请更新 Android System WebView" }
        val id = java.util.UUID.randomUUID().toString()
        val pending = CompletableDeferred<JSONObject>()
        requests[id] = pending
        return try {
            web.evaluateJavascript("window.craftCommand(${JSONObject.quote(id)},${JSONObject.quote(action)},$params)", null)
            val result = withTimeout(120_000) { pending.await() }
            if (action == "mode" && result.optBoolean("editing") != engineEditing) {
                engineEditing = result.optBoolean("editing")
                refreshIme()
            }
            result
        } finally { requests.remove(id); packets.remove(id) }
    }

    private fun receive(raw: String) {
        try {
            val packet = JSONObject(raw)
            if (engine != CraftEngine.PDF && packet.optString("event") == "officeSelection") {
                officeCanCopySelection = packet.optBoolean("canCopy")
                val started = packet.optBoolean("started")
                if (officeCanCopySelection && (started || packet.optBoolean("dragging")) && fingerDown && web.hasWindowFocus()) {
                    if (started) web.performHapticFeedback(android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE)
                    if (magnifier == null) magnifier = android.widget.Magnifier.Builder(web).build()
                    magnifier?.show(fingerX, fingerY)
                } else if (!officeCanCopySelection) {
                    magnifier?.dismiss()
                    magnifier = null
                }
                onChanged?.invoke()
                return
            }
            if (engine == CraftEngine.PDF && packet.optString("event") == "pasteRequested") {
                if (interactionMode == "edit" && !menuEditing && web.hasWindowFocus()) onPdfPaste?.invoke(null, false)
                return
            }
            if (engine == CraftEngine.PDF && packet.optString("event") == "print") {
                onPrintRequested?.invoke()
                return
            }
            if (packet.optString("event") == "interactionMode") {
                val mode = packet.optString("mode")
                if (mode !in setOf("read", "edit", "select")) return
                val couldType = textEditing
                interactionMode = mode
                if (couldType != textEditing) refreshIme()
                pdfCanCopySelection = packet.optBoolean("canCopy")
                pdfCanPasteObject = packet.optBoolean("canPaste")
                onChanged?.invoke()
                return
            }
            if ((engine == CraftEngine.PDF || engine == CraftEngine.DECK) && packet.optString("event") == "readingBars") {
                readingBarsHidden = packet.optBoolean("hidden")
                onChanged?.invoke()
                return
            }
            if (packet.optString("event") == "menu") {
                onMenu?.invoke(packet)
                return
            }
            if (packet.optString("event") == "menuState") {
                val open = packet.optBoolean("open")
                if (open != menuEditing) {
                    menuEditing = open
                    refreshIme()
                }
                onMenuStateChange?.invoke(open)
                return
            }
            if (packet.optString("event") == "ai") {
                receiveAi(packet)
                return
            }
            if (packet.optString("event") == "file") {
                receiveFile(packet)
                return
            }
            if (engine == CraftEngine.PDF && packet.optString("event") == "exportFinished") {
                onExportFinished?.invoke(packet.optBoolean("written"))
                return
            }
            if (packet.optString("event") == "pdfExport") {
                val action = packet.optString("action")
                if (engine == CraftEngine.PDF && action in setOf("export.ocr", "export.epub")) onPdfExportRequested?.invoke(action)
                return
            }
            if (packet.optString("event") == "save") {
                if (engine != CraftEngine.PDF) savePending = true
                onSaveRequested?.invoke(packet.optBoolean("copy"))
                return
            }
            val id = packet.getString("id")
            val pending = requests[id] ?: return
            val data = packets.getOrPut(id) { StringBuilder() }
            check(packet.getInt("offset") == data.length && data.length < 128 * 1024 * 1024) { "Invalid bridge packet" }
            data.append(packet.getString("chunk"))
            if (packet.getBoolean("end")) {
                packets.remove(id)
                // A document save is one huge base64 string. Never materialise the whole JSON as
                // a JSONObject here: decode it in bounded slices straight to a file instead.
                if (data.length > 1_000_000 && data.indexOf("\"base64\":\"") >= 0) {
                    val reply = data
                    ioScope.launch {
                        try {
                            val response = largeReplyFile(reply)
                            if (!pending.complete(response)) File(response.getString("__replyFile")).delete()
                        } catch (e: kotlinx.coroutines.CancellationException) { pending.cancel(e); throw e }
                        catch (e: Throwable) { pending.completeExceptionally(IllegalStateException(e.message ?: "保存失败", e)) }
                    }
                } else {
                    val response = JSONObject(data.toString())
                    if (response.optBoolean("ok")) pending.complete(response.optJSONObject("data") ?: JSONObject())
                    else pending.completeExceptionally(IllegalStateException(response.optString("error", "操作失败")))
                }
            }
        } catch (e: Exception) { Log.e("CraftReader", "Bridge response failed", e) }
    }

    /**
     * Decode a big base64 reply in bounded steps, straight to a cache file. The JSON envelope is
     * read in place (a StringBuilder), never copied to a second String, and each slice is at most
     * 8 KB of base64 — so a 54 MB PDF no longer needs one 57 MB allocation on the main thread.
     */
    private fun largeReplyFile(data: StringBuilder): JSONObject {
        val payload = craftReplyPayload(data)
        val start = payload.start
        val end = payload.end
        val result = payload.metadata
        return result.put("__replyFile", decodeReplyFile(data, start, end).absolutePath)
    }

    private fun decodeReplyFile(data: StringBuilder, start: Int, end: Int): File {
        val file = File.createTempFile("craft-reply-", ".bin", web.context.cacheDir)
        try {
            // A multiple of four: every slice is whole base64 groups, with padding only in the last.
            val step = 8192
            var pos = start
            file.outputStream().buffered().use { out ->
                while (pos + step <= end) {
                    out.write(android.util.Base64.decode(data.substring(pos, pos + step), android.util.Base64.DEFAULT))
                    pos += step
                }
                if (pos < end) out.write(android.util.Base64.decode(data.substring(pos, end), android.util.Base64.DEFAULT))
            }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return file
    }

    private fun receiveAi(packet: JSONObject) {
        val id = packet.optString("id")
        if (id.length !in 1..40) return
        val data = aiPackets.getOrPut(id) { StringBuilder() }
        val chunk = packet.optString("chunk")
        if (packet.optInt("offset") != data.length || data.length > 2_000_000 || chunk.length > 40_000) {
            aiPackets.remove(id)
            deliverAi(id, false, "AI 请求无法读取")
            return
        }
        data.append(chunk)
        if (!packet.optBoolean("end")) return
        aiPackets.remove(id)
        val body = try { JSONObject(data.toString()) } catch (_: Exception) {
            deliverAi(id, false, "AI 请求无法读取")
            return
        }
        val command = body.optString("command")
        val capability = CraftPdfAi.capability(command)
        val text = body.optString("text")
        val instruction = body.optString("instruction")
        if (capability == null || text.isBlank() || text.length > CraftPdfAi.MAX_TEXT * 2 || instruction.length > CraftPdfAi.MAX_INSTRUCTION * 2) {
            deliverAi(id, false, "AI 请求无效")
            return
        }
        if (command != "ai.summary" && instruction.isBlank()) {
            deliverAi(id, false, "请填写问题或目标语言")
            return
        }
        val config = try { OnlineAiSettings(web.context.applicationContext).read(capability) } catch (e: Exception) {
            Log.e("CraftReader", "AI settings unavailable", e)
            deliverAi(id, false, "无法读取应用的 AI 设置")
            return
        }
        if (!config.enabled) {
            deliverAi(id, false, if (command == "ai.translate") "请先在应用设置里配置翻译" else "请先在应用设置里配置文件 AI")
            return
        }
        val messages = CraftPdfAi.messages(command, instruction, text)
        aiScope.launch {
            try {
                deliverAi(id, true, OnlineAiClient().chat(config, messages))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                Log.e("CraftReader", "AI request failed", e)
                deliverAi(id, false, e.message ?: "处理失败")
            }
        }
    }

    private fun receiveFile(packet: JSONObject) {
        val id = packet.optString("id")
        val receipt = packet.optLong("receipt")
        if (id.length !in 1..80) { finishFileExport(receipt, false); return }
        val name = packet.optString("name").ifBlank { "export" }
        val data = filePackets.getOrPut(id) { StringBuilder() }
        if (!fileNames.containsKey(id)) fileNames[id] = name
        val chunk = packet.optString("chunk")
        if (packet.optInt("offset") != data.length || data.length > 90_000_000 || chunk.length > 40_000) {
            filePackets.remove(id)
            fileNames.remove(id)
            finishFileExport(receipt, false)
            return
        }
        data.append(chunk)
        if (!packet.optBoolean("end")) return
        filePackets.remove(id)
        val stored = fileNames.remove(id) ?: name
        ioScope.launch {
            var decoded: File? = null
            try {
                val file = decodeReplyFile(data, 0, data.length)
                decoded = file
                require(file.length() in 1..64L * 1024 * 1024)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    val callback = onFileExported
                    if (!destroyed && callback != null) {
                        callback(stored, file, packet.optBoolean("groupedImages"), packet.optBoolean("attachment"), receipt)
                        decoded = null
                    } else finishFileExport(receipt, false)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.e("CraftReader", "Export decoding failed", e); finishFileExport(receipt, false) }
            finally { decoded?.delete() }
        }
    }

    fun finishFileExport(receipt: Long, written: Boolean) {
        if (receipt !in 1L..0xffff_ffffL) return
        handler.post {
            if (!destroyed) web.evaluateJavascript("window.craftCommand(crypto.randomUUID(),'exportAck',{receipt:$receipt,written:$written})", null)
        }
    }

    private fun refreshIme() {
        val ime = web.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        if (!textEditing) ime.hideSoftInputFromWindow(web.windowToken, 0)
        ime.restartInput(web)
    }

    fun deliverMenu(id: String, payload: JSONObject) {
        if (destroyed) return
        val js = "window.craftMenuReply&&window.craftMenuReply(${JSONObject.quote(id)},$payload)"
        handler.post { if (!destroyed) web.evaluateJavascript(js, null) }
    }

    fun deliverMenuAi(id: String, text: String) {
        if (destroyed) return
        val js = "window.craftMenuAi&&window.craftMenuAi(${JSONObject.quote(id)},${JSONObject.quote(text)})"
        handler.post { if (!destroyed) web.evaluateJavascript(js, null) }
    }

    fun deliverMenuAiThink(id: String, text: String) {
        if (destroyed) return
        val js = "window.craftMenuAiThink&&window.craftMenuAiThink(${JSONObject.quote(id)},${JSONObject.quote(text)})"
        handler.post { if (!destroyed) web.evaluateJavascript(js, null) }
    }

    private fun deliverAi(id: String, ok: Boolean, text: String) {
        if (destroyed) return
        val replyId = java.util.UUID.randomUUID().toString()
        val params = JSONObject().put("request", id).put("ok", ok).put("text", text.take(CraftPdfAi.MAX_TEXT * 2))
        web.evaluateJavascript("window.craftCommand(${JSONObject.quote(replyId)},\"aiResult\",$params)", null)
    }

    fun open(file: File, nextIdentity: String, displayName: String = file.name) {
        endOfficeTouch()
        check(error == null && !destroyed)
        if (identity == nextIdentity) {
            Log.i("CraftReader", "PERF instance=$instance cached document restored")
            return
        }
        officeCanCopySelection = false
        savePending = false
        identity = nextIdentity
        started = SystemClock.elapsedRealtime()
        loaded = false
        document = java.util.UUID.randomUUID().toString() to file
        web.evaluateJavascript("window.craftMenuReset&&window.craftMenuReset()", null)
        Log.i("CraftReader", "PERF instance=$instance reuse WASM, replace document")
        val url = org.json.JSONObject.quote("/document/${document.first}.${file.extension}")
        val name = org.json.JSONObject.quote(displayName)
        val action = { web.evaluateJavascript("window.openCraftDocument($url, $name)", null) }
        if (hostLoaded) action() else pendingOpen = action
    }

    private fun fail(detail: String) {
        Log.e("CraftReader", detail)
        val reason = when {
            listOf("password", "encrypt", "密码").any { detail.contains(it, true) } -> R.string.craft_locked
            listOf("corrupt", "invalid", "format", "unsupported", "parse").any { detail.contains(it, true) } -> R.string.craft_format
            detail.contains("Resource failed", true) -> R.string.craft_read_failed
            else -> R.string.craft_engine_failed
        }
        error = web.context.getString(reason)
        onChanged?.invoke()
    }

    private fun engineStopped(detail: String, rendererGone: Boolean) {
        if (destroyed) return
        Log.e("CraftReader", detail)
        error = web.context.getString(if (engine == CraftEngine.PDF && loaded)
            R.string.craft_pdf_stopped else R.string.craft_engine_failed)
        val notify = onChanged
        CraftSessionCache.forgetFailed(this)
        destroy(rendererGone)
        notify?.invoke()
    }

    fun destroy(rendererGone: Boolean = false) {
        if (destroyed) return
        Log.i("CraftReader", "CACHE destroy instance=$instance engine=$engine")
        if (rendererGone) passwordRequest = null else answerPassword(null)
        destroyed = true
        pendingOpen = null
        endOfficeTouch()
        onPdfPaste = null
        onPdfPage = null
        aiScope.cancel()
        ioScope.cancel()
        aiPackets.clear()
        filePackets.clear()
        fileNames.clear()
        val pendingRequests = requests.values.toList()
        requests.clear()
        pendingRequests.forEach { it.completeExceptionally(IllegalStateException("引擎已关闭")) }
        packets.clear()
        pasteImages.clear()
        inputs.clear()
        discarded = true
        onChanged = null
        onPrintRequested = null
        onPdfExportRequested = null
        onSaveRequested = null
        onFileExported = null
        onExportFinished = null
        onFilePickerRequested = null
        onSelectionStarted = null
        onMenu = null
        onMenuStateChange = null
        menuEditing = false
        (web.parent as? ViewGroup)?.removeView(web)
        if (!rendererGone) web.stopLoading()
        web.destroy()
    }
}

private fun blocked() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
