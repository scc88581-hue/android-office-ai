package com.tools123.epubreader.ui.editor

import android.webkit.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

class CodeMirrorController {
    internal var web: WebView? = null
    internal var receiver: ((String) -> Unit)? = null
    internal val buffer = StringBuilder()
    fun preview(show: Boolean) { web?.evaluateJavascript("textEditor.preview($show)", null) }
    fun action(name: String) { web?.evaluateJavascript("textEditor.action(${JSONObject.quote(name)})", null) }
    fun export(onText: (String) -> Unit) {
        if (receiver != null) return
        buffer.clear(); receiver = onText
        web?.evaluateJavascript("textEditor.export()", null)
    }
}

/** Offline, unmodified CodeMirror editing core; Android owns file access and saving. */
@Composable
fun CodeMirrorEditor(controller: CodeMirrorController, initialText: String, markdown: Boolean,
    enabled: Boolean, onDirty: () -> Unit, onReady: () -> Unit, onError: (String) -> Unit, modifier: Modifier = Modifier) {
    val dirty by rememberUpdatedState(onDirty)
    val ready by rememberUpdatedState(onReady)
    val error by rememberUpdatedState(onError)
    DisposableEffect(controller) { onDispose {
        controller.receiver = null; controller.buffer.clear(); controller.web?.destroy(); controller.web = null
    } }
    AndroidView(modifier = modifier, factory = { context ->
        val assets = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context)).build()
        WebView(context).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            controller.web = this
            isFocusable = true; isFocusableInTouchMode = true
            setOnTouchListener { v, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) v.requestFocus(); false }
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                    if (request.url.scheme == "https" && request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN)
                        assets.shouldInterceptRequest(request.url) ?: blocked() else blocked()
                private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), byteArrayOf().inputStream())
                override fun onPageFinished(view: WebView, url: String) {
                    initialText.chunked(32768).forEach { view.evaluateJavascript("textEditor.loadPart(${JSONObject.quote(it)})", null) }
                    view.evaluateJavascript("textEditor.loadComplete($markdown)", null)
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    error("编辑器进程已退出，请重新打开文件；未保存内容可能丢失")
                    return true
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(this, "TextEditorNative", setOf("https://${WebViewAssetLoader.DEFAULT_DOMAIN}")) { _, message, _, mainFrame, _ ->
                    if (mainFrame) try {
                        val data = JSONObject(message.data ?: "")
                        when (data.optString("type")) {
                            "ready" -> ready()
                            "dirty" -> dirty()
                            "text" -> if (controller.receiver != null) {
                                require(data.getInt("offset") == controller.buffer.length)
                                require(controller.buffer.length + data.getString("text").length <= 8 * 1024 * 1024)
                                controller.buffer.append(data.getString("text"))
                                if (data.getBoolean("end")) {
                                    val callback = controller.receiver; controller.receiver = null
                                    val text = controller.buffer.toString(); controller.buffer.clear(); callback?.invoke(text)
                                }
                            }
                        }
                    } catch (e: Exception) { controller.receiver = null; controller.buffer.clear(); error(e.message ?: "编辑器通信失败") }
                }
                loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/text-editor/index.html")
            } else error("请更新 Android System WebView 后再编辑")
        }
    }, update = { it.evaluateJavascript("window.textEditor?.enable($enabled)", null) })
}
