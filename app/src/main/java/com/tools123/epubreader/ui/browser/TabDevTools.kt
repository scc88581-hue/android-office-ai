package com.tools123.epubreader.ui.browser

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.webkit.WebView
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** An in-process client for Chromium's abstract socket. No listening TCP port is created. */
private class DevToolsSocket : Socket() {
    private val local = LocalSocket()
    private var timeout = 0
    override fun connect(endpoint: SocketAddress, timeout: Int) {
        local.connect(LocalSocketAddress("webview_devtools_remote_${Process.myPid()}", LocalSocketAddress.Namespace.ABSTRACT))
        local.soTimeout = this.timeout
    }
    override fun getInputStream() = local.inputStream
    override fun getOutputStream() = local.outputStream
    override fun setSoTimeout(value: Int) { timeout = value; if (local.isConnected) local.soTimeout = value }
    override fun getSoTimeout() = timeout
    override fun isConnected() = local.isConnected
    override fun close() { local.close() }
}

internal object TabDevTools {
    private val lock = Mutex()
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).socketFactory(object : SocketFactory() {
        override fun createSocket(): Socket = DevToolsSocket()
        override fun createSocket(h: String, p: Int): Socket = error("Unsupported socket")
        override fun createSocket(h: String, p: Int, l: InetAddress, lp: Int): Socket = error("Unsupported socket")
        override fun createSocket(h: InetAddress, p: Int): Socket = error("Unsupported socket")
        override fun createSocket(h: InetAddress, p: Int,l: InetAddress, lp: Int): Socket = error("Unsupported socket")
    }).connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(0,1,TimeUnit.SECONDS)).build()

    private suspend fun evaluateTarget(path: String, expression: String): String = withTimeout(6000) {
        suspendCancellableCoroutine { cont ->
            val socket = client.newWebSocket(Request.Builder().url("ws://127.0.0.1$path").build(), object : WebSocketListener() {
                override fun onOpen(ws: WebSocket, response: Response) {
                    ws.send(JSONObject().put("id",1).put("method","Runtime.evaluate").put("params",
                        JSONObject().put("expression",expression).put("returnByValue",true)).toString())
                }
                override fun onMessage(ws: WebSocket, text: String) {
                    val message = JSONObject(text)
                    if (message.optInt("id") != 1) return
                    val result = runCatching {
                        val response = message.getJSONObject("result")
                        check(!response.has("exceptionDetails")) { "页面结构读取失败" }
                        response.getJSONObject("result").opt("value")?.toString().orEmpty()
                    }
                    if (cont.isActive) cont.resumeWith(result)
                    ws.close(1000,null)
                }
                override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                    if (cont.isActive) cont.resumeWith(Result.failure(t))
                }
            })
            cont.invokeOnCancellation { socket.cancel() }
        }
    }

    // Match by a per-call marker as multiple open tabs can share exactly the same URL.
    suspend fun evaluate(view: WebView, script: String): String = lock.withLock {
        val url = view.url.orEmpty()
        require(BrowserNavigation.isWebUrl(url))
        val marker = "__readerTab" + UUID.randomUUID().toString().replace("-","")
        WebView.setWebContentsDebuggingEnabled(true)
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                view.evaluateJavascript("window.$marker=true") { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
            }
            val targets = withContext(Dispatchers.IO) {
                val request = Request.Builder().url("http://127.0.0.1/json/list").build()
                client.newCall(request).execute().use { response -> JSONArray(requireNotNull(response.body).string()) }
            }
            for (i in 0 until targets.length()) {
                val target = targets.getJSONObject(i)
                if (target.optString("type") != "page" || target.optString("url") != url) continue
                val path = URI(target.getString("webSocketDebuggerUrl")).rawPath
                if (!path.startsWith("/devtools/page/")) continue
                if (evaluateTarget(path,"window.$marker===true") != "true") continue
                val value = evaluateTarget(path,"window.$marker===true ? ($script) : null")
                android.util.Log.i("TabDevTools","Runtime.evaluate completed on selected Web tab")
                return@withLock value
            }
            error("未找到当前标签页的 CDP 目标")
        } finally {
            view.evaluateJavascript("delete window.$marker",null)
            WebView.setWebContentsDebuggingEnabled(view.context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        }
    }
}
