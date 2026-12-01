package com.tools123.epubreader.debug

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.*
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File

/** Measurement only: keeps one WebView alive while WASM iframe instances are replaced. */
class CraftLoadBenchActivity : Activity() {
    private lateinit var web: WebView
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val started = SystemClock.elapsedRealtime()
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/fixture/", WebViewAssetLoader.PathHandler { name ->
                val file = when (name) {
                    "GridCraft-test.xlsx" -> File("/sdcard/Download/GridCraft-test.xlsx")
                    "GridCraft-B.xlsx" -> File("/sdcard/Download/GridCraft-B.xlsx")
                    in setOf("Craft-A.docx", "Craft-A.pptx", "Craft-A.pdf", "Craft-B.docx", "Craft-B.pptx", "Craft-B.pdf") -> File("/sdcard/Download/Craft-tests", name)
                    else -> null
                }
                file?.takeIf { it.isFile }?.let { WebResourceResponse("application/octet-stream", null, it.inputStream()) }
            }).build()
        WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    if (request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN) {
                        val route = request.url.path.orEmpty()
                        if (route.endsWith("/engine/index.html")) {
                            val html = this@CraftLoadBenchActivity.assets.open(route.removePrefix("/assets/")).bufferedReader().use { it.readText() }
                            val probe = this@CraftLoadBenchActivity.assets.open("craft-bench/wasm-probe.js").bufferedReader().use { it.readText() }
                            return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.replace("<head>", "<head><script>$probe</script>").toByteArray()))
                        }
                        assets.shouldInterceptRequest(request.url)?.let { return it }
                    }
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    val text = message.message()
                    Log.i("CraftLoadBench", text)
                    if (text == "BENCH_BROWSER_READY") Log.i("CraftLoadBench", "BROWSER_READY_MS=${SystemClock.elapsedRealtime() - started}")
                    if (text.contains("EPUB_CRAFT_LOADED") || text.contains("EPUB_GRID_LOADED")) {
                        evaluateJavascript("window.benchDocumentReady?.()", null)
                    }
                    return true
                }
            }
        }
        setContentView(web)
        web.loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/craft-bench/host.html")
    }
    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
