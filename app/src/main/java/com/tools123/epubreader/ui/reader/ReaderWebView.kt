package com.tools123.epubreader.ui.reader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.Rect
import android.widget.ImageView
import com.tools123.epubreader.R
import com.tools123.epubreader.data.db.AnnotationEntity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.tools123.epubreader.data.pdf.PdfPages
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.ui.theme.ReaderColors
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal const val BOOK_ASSET_HOST = "appassets.androidplatform.net"

internal fun isBookAssetHost(host: String?): Boolean =
    host?.equals(BOOK_ASSET_HOST, ignoreCase = true) == true

internal fun jsMapLiteral(map: Map<String, String>): String =
    map.entries.joinToString(",", "{", "}") { (pid, text) ->
        "${quoteJs(pid)}:${quoteJs(text)}"
    }

internal fun quoteJs(value: String): String = JSONObject.quote(value)

internal fun jsMode(mode: TranslationMode): String = when (mode) {
    TranslationMode.PARALLEL -> "parallel"
    TranslationMode.ORIGINAL -> "original"
    TranslationMode.TRANSLATION -> "translation"
}

class ReaderWebViewController(
    private val booksRoot: File,
    @Volatile var activeBookId: String,
    private val pageImage: (bookId: String, page: Int) -> ByteArray? = { _, _ -> null },
) {
    @Volatile internal var engineSession: EbookEngineSession? = null

    @Volatile
    var webView: WebView? = null

    @Volatile
    var onEvent: ((ReaderEvent) -> Unit)? = null

    @Volatile
    var onAddNote: (() -> Unit)? = null

    @Volatile
    private var pendingLoad: Pair<String, String>? = null
    private val pendingScripts = CopyOnWriteArrayList<String>()

    @Volatile
    private var pageReady = false

    @Volatile
    private var transitionOverlay: ImageView? = null

    fun attach(view: WebView) {
        if (webView === view) return
        detach()
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(view.context))
            .addPathHandler("/reader-fonts/") { ReaderFonts.response(view.context, it) }
            .addPathHandler("/book/", BookPathHandler(booksRoot, pageImage) { activeBookId })
            .build()
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (!isBookAssetHost(request.url.host)) {
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        ByteArrayInputStream(ByteArray(0)),
                    )
                }
                val session = engineSession
                val prefix = session?.let { "/engine-chapter/${it.bookId}/" }
                if (prefix != null && request.url.path.orEmpty().startsWith(prefix)) {
                    val index = request.url.lastPathSegment?.removeSuffix(".html")?.toIntOrNull()
                    return runCatching {
                        require(index != null && index in session.chapters.indices)
                        WebResourceResponse("text/html", "utf-8", session.chapterHtml(index).byteInputStream())
                    }.getOrElse {
                        val message = android.text.TextUtils.htmlEncode(view.context.getString(com.tools123.epubreader.R.string.reader_error_chapter_load))
                        val retry = android.text.TextUtils.htmlEncode(view.context.getString(com.tools123.epubreader.R.string.action_retry))
                        val html = """<meta name="viewport" content="width=device-width"><style>:root{color-scheme:light dark}body{padding:1rem;font:1rem sans-serif}</style><p>$message</p><button onclick="location.reload()">$retry</button>"""
                        WebResourceResponse("text/html", "utf-8", 500, "Chapter unavailable", mapOf("Cache-Control" to "no-store"), html.byteInputStream())
                    }
                }
                return loader.shouldInterceptRequest(request.url)
            }
        }
        view.addJavascriptInterface(
            ReaderBridge { event ->
                view.post {
                    if (webView !== view) return@post
                    if (event is ReaderEvent.Ready) {
                        pageReady = true
                        drainPendingScripts(view)
                        if (engineSession != null) finishTransition()
                    }
                    if (event is ReaderEvent.VisiblePages && event.pids.isNotEmpty()) {
                        finishTransition()
                    }
                    onEvent?.invoke(event)
                }
            },
            "ReaderBridge",
        )
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        view.setBackgroundColor(0x00000000)
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        webView = view
        pageReady = false
        takePendingLoad()?.let { (html, baseUrl) -> load(html, baseUrl) }
    }

    fun detach() {
        webView?.removeJavascriptInterface("ReaderBridge")
        removeTransitionOverlay()
        webView = null
    }

    fun load(html: String, baseUrl: String) {
        val view = webView
        if (view == null) {
            storePendingLoad(html, baseUrl)
            return
        }
        pendingScripts.clear()
        pageReady = false
        view.post {
            if (webView === view) {
                holdTransitionFrame(view)
                view.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
                view.postDelayed({ finishTransition() }, 5000)
            }
        }
    }

    internal fun captureReadingPosition(bookmarks: org.json.JSONArray? = null, done: (JSONObject?) -> Unit) {
        val view = webView ?: return done(null)
        view.evaluateJavascript("window.readerPosition?.(${bookmarks ?: "[]"}) || null") { raw ->
            if (webView === view) done(runCatching { JSONObject(raw) }.getOrNull())
        }
    }

    internal fun loadEngine(session: EbookEngineSession, index: Int, ratio: Float, position: JSONObject? = null) {
        engineSession = session
        val boot = JSONObject().put("verticalWriting", session.verticalWriting).put("manifest", session.manifest()).put("index", index).put("ratio", ratio)
            .put("mode", jsMode(session.mode)).put("turnMode", session.turnMode.name).put("position", position)
            .put("background", ReaderColors.resolve(session.style).bg)
            .put("loadingText", webView?.context?.getString(R.string.reader_opening) ?: "正在加载…")
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
          <style>html,body,#reader{width:100%;height:100%;margin:0;overflow:hidden}#reader-error{position:absolute;top:40%;padding:24px}</style>
          </head><body><div id="reader"></div><div id="reader-error" hidden></div>
          <script>window.READER_BOOK=${boot.toString().replace("<", "\\u003c")};</script>
          <script src="https://$BOOK_ASSET_HOST/assets/reader-engine/prose.js"></script></body></html>"""
        load(html, "https://$BOOK_ASSET_HOST/")
    }

    private fun holdTransitionFrame(view: WebView) {
        removeTransitionOverlay()
        if (view.width <= 0 || view.height <= 0) return
        val parent = view.parent as? ViewGroup ?: return
        val bitmap = runCatching {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }.getOrNull() ?: return
        val overlay = ImageView(view.context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
            translationZ = view.translationZ + 1f
        }
        parent.addView(
            overlay,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        transitionOverlay = overlay
    }

    private fun finishTransition() {
        val overlay = transitionOverlay ?: return
        val view = webView ?: return
        view.post {
            if (transitionOverlay !== overlay) return@post
            overlay.animate()
                .alpha(0f)
                .setStartDelay(120)
                .setDuration(140)
                .withEndAction { removeTransitionOverlay() }
                .start()
        }
    }

    private fun removeTransitionOverlay() {
        val overlay = transitionOverlay ?: return
        transitionOverlay = null
        overlay.animate().cancel()
        (overlay.parent as? ViewGroup)?.removeView(overlay)
        (overlay.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.recycle()
        overlay.setImageDrawable(null)
    }

    @Synchronized
    private fun storePendingLoad(html: String, baseUrl: String) {
        pendingLoad = html to baseUrl
    }

    @Synchronized
    private fun takePendingLoad(): Pair<String, String>? {
        val pending = pendingLoad
        pendingLoad = null
        return pending
    }

    fun injectAll(map: Map<String, String>) {
        if (map.isEmpty()) return
        runScript("trReceive(${jsMapLiteral(map)});")
    }

    fun inject(pid: String, text: String, show: Boolean = false) {
        runScript("trApply(${quoteJs(pid)},${quoteJs(text)},false,$show);")
    }

    fun setMode(mode: TranslationMode) {
        engineSession?.mode = mode
        runScript("trSetMode(${quoteJs(jsMode(mode))});")
    }

    fun applyStyle(style: ReadingStyle) {
        engineSession?.style = style
        val colors = ReaderColors.resolve(style)
        runCatching { android.graphics.Color.parseColor(colors.bg) }
            .onSuccess { color -> webView?.post { webView?.setBackgroundColor(color) } }
        runScript(
            "applyStyle({fontSize:${style.fontSizeSp},lineHeight:${style.lineHeight}," +
                "customFont:${quoteJs(style.customFont)},serif:${style.serif},letterSpacing:${style.letterSpacing},paragraphGap:${style.paragraphGap}," +
                "horizontalMargin:${style.horizontalMargin},englishIndent:${style.englishIndent},paragraphIndent:${style.paragraphIndent},tapToTurn:${style.tapToTurn}," +
                "bg:${quoteJs(colors.bg)},fg:${quoteJs(colors.fg)},link:${quoteJs(colors.link)},trBg:${quoteJs(colors.trBg)}});",
        )
    }

    fun retainChapters(first: Int, last: Int) {
        runScript("retainChapters($first,$last);")
    }

    fun setPageNumberVisible(visible: Boolean) {
        runScript("setPageNumberVisible($visible);")
    }

    fun restoreBookmark(position: JSONObject) {
        runScript("window.restoreBookmark?.(${position});")
    }

    fun scrollToPid(pid: String, offset: Int = 0) {
        runScript("scrollToPid(${quoteJs(pid)}, ${offset.coerceAtLeast(0)});")
    }

    fun scrollToRatio(ratio: Float) {
        runScript("scrollToRatio($ratio);")
    }

    fun appendChapter(html: String) {
        if (html.isBlank()) return
        runScript("appendChapter(${quoteJs(html)});")
    }

    fun prependChapter(html: String) {
        if (html.isBlank()) return
        runScript("prependChapter(${quoteJs(html)});")
    }

    fun scrollToAnchor(anchorId: String) {
        if (anchorId.isBlank()) return
        runScript("scrollToAnchor(${quoteJs(anchorId)});")
    }

    fun clearSelection() {
        runScript("clearSelection();")
    }

    fun speakMark(pid: String) {
        runScript("speakMark(${quoteJs(pid)});")
    }

    fun speakClear() {
        runScript("speakClear();")
    }

    fun requestCurrentPid() {
        runScript("reportCurrentPid();")
    }

    fun requestSelection() {
        runScript("reportSelection();")
    }

    fun requestWindow() {
        runScript("reportWindow();")
    }

    fun showLoading(pids: List<String>) {
        if (pids.isEmpty()) return
        val body = pids.joinToString(",") { quoteJs(it) }
        runScript("[$body].forEach(function (pid) { trLoading(pid); });")
    }

    fun clearLoading(pids: List<String>) {
        if (pids.isEmpty()) return
        val body = pids.joinToString(",") { quoteJs(it) }
        runScript("[$body].forEach(function (pid) { trClear(pid); });")
    }

    fun clearHighlight() {
        runScript("clearLive();")
    }

    fun applyNotes(index: Int, notes: List<AnnotationEntity>) {
        val body = notes.filter { !it.isBookmark && !it.startPid.isNullOrBlank() }.joinToString(",") { note ->
            "{id:${quoteJs(note.id)},startPid:${quoteJs(note.startPid.orEmpty())}," +
                "startOffset:${note.startOffset},endPid:${quoteJs(note.endPid ?: note.startPid.orEmpty())}," +
                "endOffset:${note.endOffset}}"
        }
        runScript("applyNotes([$body],$index);")
    }

    private fun drainPendingScripts(view: WebView) {
        if (pendingScripts.isEmpty()) return
        val scripts = pendingScripts.toList()
        pendingScripts.removeAll(scripts)
        scripts.forEach { script ->
            view.post {
                if (webView === view) view.evaluateJavascript(script, null)
            }
        }
    }

    private fun runScript(script: String) {
        val view = webView
        if (view == null || !pageReady) {
            pendingScripts += script
            return
        }
        view.post {
            if (webView === view) view.evaluateJavascript(script, null)
        }
    }
}

internal class BookPathHandler(
    private val booksRoot: File,
    private val pageImage: (bookId: String, page: Int) -> ByteArray? = { _, _ -> null },
    private val activeBookId: () -> String,
) : WebViewAssetLoader.PathHandler {

    override fun handle(path: String): WebResourceResponse? {
        val file = resolve(path)
        if (file != null) return WebResourceResponse(mimeOf(file), null, file.inputStream())
        return pagePicture(path)
    }

    private fun pagePicture(path: String): WebResourceResponse? {
        val (bookId, relative) = insideBook(path) ?: return null
        val page = PdfPages.pageOf(relative) ?: return null
        val bytes = pageImage(bookId, page) ?: return null
        return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(bytes))
    }

    internal fun resolve(path: String): File? {
        val (bookId, relative) = insideBook(path) ?: return null
        val extracted = File(booksRoot, "$bookId/extracted").canonicalFile
        val file = File(extracted, relative).canonicalFile
        if (!file.toPath().startsWith(extracted.toPath())) return null
        return com.tools123.epubreader.data.repo.IndexedEpub.resource(extracted, relative)
    }

    private fun insideBook(path: String): Pair<String, String>? {
        val relative = path.removePrefix("/").removePrefix("book/").trimStart('/')
        if (relative.isBlank()) return null
        if (relative.contains("..")) return null
        val lower = relative.lowercase()
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) return null
        val bookId = activeBookId().trim('/')
        if (bookId.isEmpty()) return null
        if (!relative.startsWith("$bookId/extracted/")) return null
        return bookId to relative.removePrefix("$bookId/extracted/")
    }

    private fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "xhtml", "html", "htm" -> "application/xhtml+xml"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        else -> "application/octet-stream"
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderWebView(controller: ReaderWebViewController, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SelectingWebView(context) { controller.onAddNote?.invoke() }.apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                controller.attach(this)
            }
        },
        onRelease = { view ->
            controller.detach()
            view.destroy()
        },
    )
}

private const val NOTE_MENU_ITEM = 0x4e01

private class SelectingWebView(
    context: android.content.Context,
    private val onAddNote: () -> Unit,
) : WebView(context) {
    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(NoteActionMode(callback, context, onAddNote))

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(NoteActionMode(callback, context, onAddNote), type)
}

private class NoteActionMode(
    private val inner: ActionMode.Callback,
    private val context: android.content.Context,
    private val onAddNote: () -> Unit,
) : ActionMode.Callback2() {
    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        val created = inner.onCreateActionMode(mode, menu)
        addNote(menu)
        return created
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        val prepared = inner.onPrepareActionMode(mode, menu)
        val added = addNote(menu)
        return prepared || added
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        if (item.itemId == NOTE_MENU_ITEM) {
            onAddNote()
            mode.finish()
            return true
        }
        return inner.onActionItemClicked(mode, item)
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        inner.onDestroyActionMode(mode)
    }

    override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
        val source = inner
        if (source is ActionMode.Callback2) source.onGetContentRect(mode, view, outRect)
        else super.onGetContentRect(mode, view, outRect)
    }

    private fun addNote(menu: Menu): Boolean {
        if (menu.findItem(NOTE_MENU_ITEM) != null) return false
        menu.add(Menu.NONE, NOTE_MENU_ITEM, 0, context.getString(R.string.reader_add_note))
        return true
    }
}
