package com.tools123.epubreader.ui.browser

import android.annotation.SuppressLint
import android.content.MutableContextWrapper
import android.widget.FrameLayout
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.MotionEvent
import kotlin.math.abs
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.tools123.epubreader.data.web.WebAnswerSink
import com.tools123.epubreader.ui.reader.quoteJs

object BrowserScript {

    /** The page script built from the vendored Interline translator: see `browser-translate/`. */
    const val ASSET = "interline-translate.js"

    /**
     * The one global the script publishes. Every call from here goes through it, so a name written
     * here and a name published by the entry are checked against each other in one place.
     */
    const val GLOBAL = "window.InterlineTr"

    fun load(context: Context): String =
        context.assets.open(ASSET).bufferedReader().use { it.readText() }
}

data class PageState(
    val url: String,
    val title: String,
    val loading: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
)

class BrowserWebViewController(private val script: String, private val taskProfile: String? = null) {

    @Volatile
    var webView: WebView? = null

    @Volatile
    var onState: ((PageState) -> Unit)? = null

    /** Words the page asked to have translated, and the only way to put the answers back. */
    @Volatile
    var onBatch: ((WebBatch, WebAnswerSink) -> Unit)? = null

    /** A batch the page gave up on (it moved on, the reader switched translation off). */
    @Volatile
    var onBatchCancel: ((String) -> Unit)? = null

    @Volatile
    var onLoadFailed: ((String) -> Unit)? = null

    private val window = RequestWindow()

    /**
     * The batches the page is still waiting on, keyed by the id the page script used, with the page
     * each was asked on. Touched on the main thread only: every bridge call goes through `view.post`.
     */
    private val batches = HashMap<String, PageBatch>()

    @Volatile
    private var translating = false

    /** What the page script runs with, kept so a new page gets the same settings. */
    @Volatile
    private var config = WebTranslateConfig()

    @Volatile
    private var pendingUrl: String? = null
    private var lastLoadId: Int? = null
    private var pageClosed = false
    private var parkedHistory: android.os.Bundle? = null
    private var parkedUrl: String? = null

    fun releaseParkedView(): Boolean {
        val view = webView ?: return false
        if (view.isAttachedToWindow || taskProfile != null) return false
        val history = android.os.Bundle()
        parkedHistory = history.takeIf { view.saveState(it) != null }
        parkedUrl = view.url?.takeIf(BrowserNavigation::isWebUrl)
        detach()
        view.stopLoading()
        view.destroy()
        return true
    }

    fun loadRequest(call: LoadCall) {
        if (lastLoadId == call.id) return
        lastLoadId = call.id
        parkedHistory = null
        parkedUrl = null
        loadUrl(call.url)
    }

    internal var restorePosition: org.json.JSONObject? = null
    internal var manualOnCreate = false
    internal var onPosition: ((String, org.json.JSONObject) -> Unit)? = null

    private fun trackPosition(view: WebView, url: String) {
        if (!BrowserNavigation.isWebUrl(url)) return
        val restore = restorePosition?.takeIf { it.optString("url") == url }?.optJSONObject("position")
        restorePosition = null
        val initial = restore?.toString() ?: "null"
        view.evaluateJavascript("""(()=>{
            if(window.__readerPositionInstalled){window.__readerPositionSave?.();return;}
            window.__readerPositionInstalled=true;
            const root=document.scrollingElement||document.documentElement;
            function path(el){
                const indices=[];
                while(el && el!==document.documentElement && indices.length<32){
                    indices.unshift(Array.prototype.indexOf.call(el.parentElement.children,el));el=el.parentElement;
                }
                return indices;
            }
            let pane=null,timer;
            const save=()=>ReaderTaskPosition.save(location.href,JSON.stringify({x:root.scrollLeft,y:root.scrollTop,
                path:pane?path(pane):[],px:pane?.scrollLeft||0,py:pane?.scrollTop||0}));
            let restoring=true;
            window.__readerPositionSave=()=>{if(!restoring)save()};
            document.addEventListener('scroll',e=>{
                if(restoring)return;
                if(e.target instanceof Element && e.target!==root)pane=e.target;
                if(!timer)timer=setTimeout(()=>{timer=0;save()},120);
            },true);
            const p=$initial;
            let tries=0;
            function restore(){
                if(p){
                    root.scrollTo({left:p.x,top:p.y,behavior:'instant'});
                    pane=p.path?.length?p.path.reduce((e,i)=>e?.children[i],document.documentElement):null;
                    pane?.scrollTo({left:p.px,top:p.py,behavior:'instant'});
                    if(++tries<12 && (Math.abs(root.scrollTop-p.y)>2 || (p.path?.length && (!pane || Math.abs(pane.scrollTop-p.py)>2)))){
                        setTimeout(restore,150);return;
                    }
                }
                restoring=false;save();
            }
            restore();
            document.addEventListener('visibilitychange',()=>{if(document.hidden&&!restoring)save()});
        })()""",null)
    }

    var taskDownloadId: Long? = null
        private set

    fun obtainView(context: Context): WebView {
        val view = webView ?: (if (taskProfile == null) WebView(MutableContextWrapper(context)) else TaskWebView(MutableContextWrapper(context), taskProfile)).also {
            it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (it is TaskWebView) it.manual = manualOnCreate
            attach(it)
        }
        (view.context as? MutableContextWrapper)?.baseContext = context
        (view.parent as? ViewGroup)?.removeView(view)
        view.onResume()
        return view
    }

    fun parkView(view: WebView) {
        view.onPause()
        (view.context as? MutableContextWrapper)?.let { it.baseContext = it.applicationContext }
    }

    fun closePage() {
        pageClosed = true
        parkedHistory = null
        parkedUrl = null
        stopTranslate()
        pendingUrl = null
        lastLoadId = null
        cancelPageBatches()
        webView?.apply { stopLoading(); loadUrl("about:blank"); clearHistory() }
    }

    fun destroy() {
        val view = webView
        detach()
        (view?.parent as? ViewGroup)?.removeView(view)
        view?.stopLoading()
        view?.destroy()
        pendingUrl = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(view: WebView) {
        detach()
        var startX = 0f
        var startY = 0f
        var startTime = 0L
        var singleTouch = true
        if (taskProfile == null) view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x; startY = event.y; startTime = event.eventTime; singleTouch = true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> singleTouch = false
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    val direction = if (dx > 0) -1 else 1
                    if (singleTouch && abs(dx) > 96 * view.resources.displayMetrics.density &&
                        abs(dx) > abs(dy) * 2 && event.eventTime - startTime < 700 &&
                        !view.canScrollHorizontally(direction) &&
                        (if (dx > 0) view.canGoBack() else view.canGoForward())) {
                        // Cancel the page's click/fling before changing documents.
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        view.onTouchEvent(cancel)
                        cancel.recycle()
                        if (dx > 0) goBack() else goForward()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        view.setDownloadListener { url, userAgent, disposition, mime, _ ->
            if (taskProfile == null) BrowserDownloads.enqueue(view.context, url, userAgent, disposition, mime)
            else if ((view as TaskWebView).manual)
                taskDownloadId = BrowserDownloads.enqueue(view.context, url, userAgent, disposition, mime, taskFile = true)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (taskProfile != null) return !BrowserNavigation.isWebUrl(url)
                if (!BrowserNavigation.shouldBlock(url)) return false
                // Never launch arbitrary apps or replace the page for an unsupported scheme.
                // Only explicit top-level taps may use a supplied web fallback.
                if (request.isForMainFrame && request.hasGesture()) {
                    BrowserNavigation.webFallback(url)?.let(view::loadUrl)
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                cancelPageBatches()
                report(view, url = url, title = "", loading = true)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url == "about:blank") { view.clearHistory(); return }
                if (pageClosed) return
                if (taskProfile != null) trackPosition(view,url)
                if (taskProfile == null || translating) startPageScript(view)
                report(view, url = url, loading = false)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                report(view, url = url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                onLoadFailed?.invoke(error.description?.toString().orEmpty())
                report(view, url = request.url.toString(), loading = false)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                if (!request.isForMainFrame) return
                onLoadFailed?.invoke("HTTP ${errorResponse.statusCode}")
                report(view, url = request.url.toString(), loading = false)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, progress: Int) {
                if (view === null || view !== webView) return
                report(view, loading = progress < 100)
            }
        }
        if (taskProfile != null) view.addJavascriptInterface(object {
            @JavascriptInterface fun save(url: String, raw: String) {
                if (raw.length > 1024 || url.length > 8192) return
                view.post {
                    if (webView !== view || view.url != url || !BrowserNavigation.isWebUrl(url)) return@post
                    val pos = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return@post
                    val indices = org.json.JSONArray()
                    val path = pos.optJSONArray("path")
                    for (i in 0 until minOf(path?.length() ?: 0, 32)) indices.put(path!!.optInt(i).coerceIn(0,100000))
                    val clean = org.json.JSONObject().put("path",indices)
                    for (key in listOf("x","y","px","py")) clean.put(key,pos.optInt(key).coerceIn(0,100000000))
                    onPosition?.invoke(url,clean)
                }
            }
        },"ReaderTaskPosition")
        view.addJavascriptInterface(
            BrowserBridge(
                onBatch = { requestId, itemsJson, contextJson ->
                    view.post {
                        if (webView !== view || !translating) return@post
                        val id = requestId.take(WebPieces.MAX_REQUEST_ID_CHARS)
                        if (id.isEmpty() || batches.containsKey(id)) return@post
                        if (!window.allow(System.currentTimeMillis())) {
                            view.evaluateJavascript("$GLOBAL && $GLOBAL.batchError(${quoteJs(id)},'请求过于频繁，请稍后重试');", null)
                            return@post
                        }
                        val page = WebPieces.parsePage(contextJson)
                        val pieces = WebPieces.parseBatch(itemsJson, page)
                        val batch = PageBatch(id)
                        batches[id] = batch
                        val answer = PageAnswer(batch)
                        answer.answered(WebPieces.skippedOriginals(itemsJson))
                        if (pieces.isEmpty()) answer.finish()
                        else onBatch?.invoke(WebBatch(id, pieces), answer) ?: answer.fail("翻译服务暂不可用")
                    }
                },
                onCancel = { requestId ->
                    view.post {
                        if (webView !== view) return@post
                        if (batches.remove(requestId) != null) onBatchCancel?.invoke(requestId)
                    }
                },
            ),
            BRIDGE_NAME,
        )
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
        }
        webView = view
        val history = parkedHistory
        val fallback = parkedUrl
        parkedHistory = null
        parkedUrl = null
        if (pendingUrl == null && history != null && view.restoreState(history) != null) return
        if (pendingUrl == null) pendingUrl = fallback
        pendingUrl?.let { url ->
            pendingUrl = null
            view.loadUrl(url)
        }
    }

    private fun cancelPageBatches() {
        val ids = batches.keys.toList()
        batches.clear()
        ids.forEach { onBatchCancel?.invoke(it) }
    }

    fun detach() {
        webView?.setOnTouchListener(null)
        webView?.setDownloadListener(null)
        webView?.removeJavascriptInterface(BRIDGE_NAME)
        webView = null
        cancelPageBatches()
    }

    fun loadUrl(url: String) {
        if (url.isBlank()) return
        if (BrowserNavigation.shouldBlock(url)) {
            if (taskProfile == null) BrowserNavigation.webFallback(url)?.let(::loadUrl)
            return
        }
        pageClosed = false
        val view = webView
        if (view == null) {
            pendingUrl = url
            return
        }
        view.loadUrl(url)
    }

    fun goBack(): Boolean {
        val view = webView ?: return false
        val history = view.copyBackForwardList()
        val previous = history.currentIndex - 1
        if (previous < 0 || history.getItemAtIndex(previous)?.url == "about:blank") return false
        view.goBack()
        return true
    }

    fun goForward() {
        webView?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reload() {
        webView?.reload()
    }

    fun stopLoading() {
        webView?.stopLoading()
    }

    /** Turns page translation on, with the settings the reader has now. */
    fun startTranslate(next: WebTranslateConfig) {
        config = next
        translating = true
        if (taskProfile != null) { webView?.let(::startPageScript); return }
        call("start(${quoteJs(next.toJson())})")
    }

    /** Takes the 译文 out of the page, and drops whatever that page was still waiting on. */
    fun stopTranslate() {
        if (!translating) return
        translating = false
        cancelPageBatches()
        call("pause()")
    }

    /** One attribute write in the page: bilingual, the 译文 alone, or the page's own words. */
    fun retryFailed() { call("retryFailed()") }

    fun setDisplayMode(mode: String) {
        config = config.copy(displayMode = mode)
        call("setDisplayMode(${quoteJs(mode)})")
    }

    private fun startPageScript(view: WebView) {
        // A new document starts the page script again from nothing, so a batch the old document was
        // waiting on has nowhere to go: it is dropped here rather than answered into a dead page.
        // Some sites deliver onPageFinished repeatedly for the same document.
        // Re-injection would remove every translation and restart the queue.
        view.evaluateJavascript("if (!window.InterlineTr) { $script\n }", null)
        if (translating) {
            view.evaluateJavascript(
                "$GLOBAL && $GLOBAL.start(${quoteJs(config.toJson())});",
                null,
            )
        }
    }

    private fun call(what: String) {
        webView?.post {
            webView?.evaluateJavascript("$GLOBAL && $GLOBAL.$what;", null)
        }
    }

    private fun report(
        view: WebView,
        url: String = view.url.orEmpty(),
        title: String = view.title.orEmpty(),
        loading: Boolean = false,
    ) {
        if (pageClosed || url == "about:blank") return
        onState?.invoke(
            PageState(
                url = url,
                title = title,
                loading = loading,
                canGoBack = view.canGoBack(),
                canGoForward = view.canGoForward(),
            ),
        )
    }

    /**
     * The way back into the page for one batch.
     *
     * Each call waits its turn in the WebView's own queue, which keeps the batch state on one thread
     * and keeps partial answers, final answers and the end of a batch in the order they were decided.
     * Every call first checks that this batch is still what the page is waiting on: once the page has
     * moved on, been reloaded, or had this batch ended, the answers are dropped.
     */
    private inner class PageAnswer(private val batch: PageBatch) : WebAnswerSink {

        private val requestId: String get() = batch.requestId

        override fun partial(pieceId: String, text: String) {
            val view = webView ?: return
            view.post {
                if (webView !== view || !holds()) return@post
                val index = pieceId.toIntOrNull() ?: return@post
                if (pieceId in batch.finalized) return@post
                val delta = streamDelta(batch.shown[pieceId], text) ?: return@post
                batch.shown[pieceId] = text
                evaluate(view, "$GLOBAL.seg(${quoteJs(requestId)},$index,${quoteJs(delta)});")
            }
        }

        override fun answered(answers: Map<String, String>) {
            val view = webView ?: return
            view.post {
                if (webView !== view || !holds()) return@post
                finalAnswers(batch.finalized, answers).forEach { (pid, text) ->
                    val index = pid.toIntOrNull() ?: return@forEach
                    batch.shown.remove(pid)
                    evaluate(view, "$GLOBAL.segDone(${quoteJs(requestId)},$index,${quoteJs(text)});")
                }
            }
        }

        override fun finish() {
            end("batchDone", "")
        }

        override fun fail(message: String) {
            end("batchError", ",${quoteJs(message)}")
        }

        /** Ends the batch once: the page stops the spinners for every word-run it is still holding. */
        private fun end(name: String, argument: String) {
            val view = webView ?: return
            view.post {
                if (webView !== view || !holds()) return@post
                batch.settled = true
                batches.remove(requestId, batch)
                evaluate(view, "$GLOBAL.$name(${quoteJs(requestId)}$argument);")
            }
        }

        /** True while this batch is still the one the page is waiting on. */
        private fun holds(): Boolean = !batch.settled && batches[batch.requestId] === batch

        private fun evaluate(view: WebView, body: String) {
            view.evaluateJavascript("$GLOBAL && $body", null)
        }
    }

    private companion object {
        /** Every JS call here is written against the one global the page script publishes. */
        const val GLOBAL = BrowserScript.GLOBAL
    }
}

/**
 * The page script's side of the bridge: it asks for a batch of words and tells us when it has
 * stopped wanting one. Both calls arrive on the WebView's own thread.
 */
private class BrowserBridge(
    private val onBatch: (requestId: String, itemsJson: String, contextJson: String) -> Unit,
    private val onCancel: (requestId: String) -> Unit,
) {

    @JavascriptInterface
    fun requestBatch(requestId: String?, itemsJson: String?, contextJson: String?) =
        onBatch(requestId.orEmpty(), itemsJson.orEmpty(), contextJson.orEmpty())

    @JavascriptInterface
    fun cancelBatch(requestId: String?) = onCancel(requestId.orEmpty())
}

/** A batch the page is waiting on. */
private class PageBatch(val requestId: String) {
    /**
     * What has already been shown for each word-run, so the next partial answer only carries the
     * tail the page has not seen. Keyed by the word-run's id.
     */
    val shown = HashMap<String, String>()

    /**
     * Word-runs the page has already been given a final answer for. A run that is final gets no
     * further partial text: the page would append the whole run a second time.
     */
    val finalized = HashSet<String>()

    var settled = false
}

@Composable
fun BrowserWebView(
    controller: BrowserWebViewController,
    modifier: Modifier = Modifier,
    shown: Boolean = true,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            FrameLayout(context).apply { addView(controller.obtainView(context)) }
        },
        update = { host ->
            host.visibility = if (shown) View.VISIBLE else View.INVISIBLE
        },
        onRelease = { host ->
            val view = host.getChildAt(0) as? WebView
            host.removeAllViews()
            view?.let(controller::parkView)
        },
    )
}
