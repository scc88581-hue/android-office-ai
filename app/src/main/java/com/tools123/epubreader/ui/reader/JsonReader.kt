package com.tools123.epubreader.ui.reader

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.document.SourceTextCodec
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun readJsonSource(file: File): ByteArray {
    require(file.isFile) { "原始 JSON 文件不存在" }
    require(file.length() <= 12L * 1024 * 1024) { "JSON 文件超过 12 MB" }
    return SourceTextCodec.decode(file.readBytes()).toByteArray(Charsets.UTF_8)
}

/** Original-file viewer: no ReaderViewModel, translation, TTS or reading style. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun JsonReader(book: BookEntity, onBack: () -> Unit, onOpened: suspend () -> Unit) {
    val label = "JSON"
    var source by remember(book.id) { mutableStateOf<ByteArray?>(null) }
    var revision by remember(book.id) { mutableIntStateOf(0) }
    var failure by remember(book.id) { mutableStateOf<String?>(null) }
    var attempt by remember(book.id) { mutableIntStateOf(0) }
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    val opened by rememberUpdatedState(onOpened)
    LaunchedEffect(book.id, attempt) {
        failure = null
        try {
            val (content, version) = withContext(Dispatchers.IO) {
                val file = File(book.filePath)
                val bytes = readJsonSource(file)
                bytes to java.util.Arrays.hashCode(bytes)
            }
            revision = version
            source = content
            opened()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = e.message ?: "无法读取文件" }
    }
    Tools123Page(topBar = {
        Tools123TopBar(title = androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.read_only_document, label, book.title), leadingContent = {
            Tools123IconAction(Tools123Icons.arrowBack, androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.action_back), onClick = onBack)
        })
    }) {
        val bytes = source
        if (failure != null || bytes == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(failure ?: "正在读取 $label…")
                    if (failure != null) TextButton(onClick = { attempt++ }) { Text("重试") }
                }
            }
        } else key(book.id, attempt) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                WebView(context).apply {
                    layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    val assets = WebViewAssetLoader.AssetsPathHandler(context)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            if (request.url.scheme == "https" && request.url.host == BOOK_ASSET_HOST && request.method == "GET") {
                                if (request.url.path == "/document.json") return WebResourceResponse("text/plain", "utf-8", bytes.inputStream())
                                val path = request.url.path.orEmpty()
                                if (path.startsWith("/assets/json-viewer/")) {
                                    assets.handle(path.removePrefix("/assets/"))?.let { return it }
                                }
                            }
                            return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArray(0).inputStream())
                        }
                    }
                    loadUrl("https://$BOOK_ASSET_HOST/assets/json-viewer/index.html?book=${android.net.Uri.encode(book.id)}&version=$revision&lang=$language")
                }
            }, onRelease = { it.stopLoading(); it.destroy() })
        }
    }
}
