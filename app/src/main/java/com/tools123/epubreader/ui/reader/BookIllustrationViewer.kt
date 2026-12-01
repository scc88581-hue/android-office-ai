package com.tools123.epubreader.ui.reader

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI

internal fun isBookIllustrationSource(source: String, bookId: String): Boolean {
    if (source.startsWith("data:image/", ignoreCase = true)) return true
    return runCatching {
        val uri = URI(source)
        uri.scheme == "https" && isBookAssetHost(uri.host) && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            uri.normalize().path.startsWith("/book/$bookId/extracted/")
    }.getOrDefault(false)
}

internal fun illustrationHtml(source: String): String {
    val escaped = source.replace("&", "&amp;").replace("\"", "&quot;")
        .replace("<", "&lt;").replace(">", "&gt;")
    return """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=8,user-scalable=yes">
        <style>html,body{margin:0;background:#111;width:100%;min-height:100vh}img{display:block;width:100vw;height:100vh;object-fit:contain}</style>
        </head><body><img src="$escaped" alt="插图"></body></html>"""
}

private fun saveIllustration(context: Context, source: String, bookId: String, booksRoot: File) {
    require(isBookIllustrationSource(source, bookId)) { "无效的插图地址" }
    val embedded = source.startsWith("data:", ignoreCase = true)
    val file = if (embedded) null else requireNotNull(BookPathHandler(booksRoot) { bookId }.resolve(URI(source).path)) { "插图文件不可读" }
    val mimeMap = MimeTypeMap.getSingleton()
    val mime = if (file != null) mimeMap.getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        else source.substringBefore(',').substringAfter(':').substringBefore(';').lowercase()
    val extension = mimeMap.getExtensionFromMimeType(mime) ?: mime.substringAfter('/').substringBefore('+')
    val name = file?.name ?: "插图-${System.currentTimeMillis()}.$extension"
    val input = file?.inputStream() ?: run {
        val comma = source.indexOf(',')
        require(comma > 0) { "插图数据格式无效" }
        val data = source.substring(comma + 1)
        val decoded = java.net.URLDecoder.decode(data.replace("+", "%2B"), Charsets.ISO_8859_1.name())
        val raw = if (source.substring(0, comma).endsWith(";base64", ignoreCase = true))
            android.util.Base64.decode(decoded, android.util.Base64.DEFAULT)
        else if (data.any { it.code > 127 }) android.net.Uri.decode(data).toByteArray() else decoded.toByteArray(Charsets.ISO_8859_1)
        raw.inputStream()
    }
    input.use {
        val resolver = context.contentResolver
        val gallery = mime.startsWith("image/") && mime != "image/svg+xml"
        val collection = if (gallery) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (gallery) "Pictures/书籍插图" else "Download/书籍插图")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(collection, values)) { "无法创建图片文件" }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output -> check(it.copyTo(output) > 0) { "插图为空" } }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}

/** A separate viewport; zooming never changes the book WebView or its scroll position. */
@Composable
internal fun BookIllustrationViewer(source: String, bookId: String, booksRoot: File, onClose: () -> Unit) {
    var viewer by remember { mutableStateOf<WebView?>(null) }
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saved by remember(source) { mutableStateOf(false) }
    fun save() {
        if (saving) return
        saved = false
        saving = true
        scope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) { saveIllustration(context, source, bookId, booksRoot) }
                saved = true
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "插图保存失败", Toast.LENGTH_LONG).show()
            } finally { saving = false }
        }
    }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF111111))) {
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                val loader = WebViewAssetLoader.Builder()
                    .addPathHandler("/book/", BookPathHandler(booksRoot) { bookId }).build()
                WebView(context).apply {
                    // A wrap-content WebView has a zero layout viewport before its image loads.
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setOnLongClickListener { save(); true }
                    setBackgroundColor(0xFF111111.toInt())
                    contentDescription = "插图，支持双指缩放和拖动"
                    settings.apply {
                        javaScriptEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                            if (isBookIllustrationSource(request.url.toString(), bookId))
                                loader.shouldInterceptRequest(request.url) ?: emptyResponse()
                            else emptyResponse()
                        private fun emptyResponse() = WebResourceResponse(
                            "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    loadDataWithBaseURL("https://$BOOK_ASSET_HOST/", illustrationHtml(source), "text/html", "utf-8", null)
                    viewer = this
                }
            }, onRelease = { it.stopLoading(); it.destroy(); viewer = null })
            if (saved) {
                Column(Modifier.fillMaxWidth().background(Color(0xFF282828)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("已保存到「书籍插图」文件夹", color = Color.White)
                    Text("仅供个人学习或欣赏，未经授权请勿公开传播或商用。", color = Color(0xFFD3D3D3),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onClose) { Text("关闭", color = Color.White) }
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = ::save, enabled = !saving) { Text(if (saving) "保存中" else "保存", color = Color.White) }
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { viewer?.loadDataWithBaseURL(
                    "https://$BOOK_ASSET_HOST/", illustrationHtml(source), "text/html", "utf-8", null)
                }) { Text("重置", color = Color.White) }
            }
        }
    }
}
