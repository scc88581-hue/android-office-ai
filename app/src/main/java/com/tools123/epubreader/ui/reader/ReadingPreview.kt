package com.tools123.epubreader.ui.reader

import android.text.TextUtils
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tools123.epubreader.data.prefs.ReadingStyle

/** A small chapter rendered with the same CSS, colors and local font files as the reading page. */
@Composable
internal fun ReadingPreview(style: ReadingStyle, sample: List<String>, language: String) {
    val context = LocalContext.current
    val document = remember(sample, language) {
        val paragraphs = sample.ifEmpty { listOf("晨光穿过窗边的树叶，落在摊开的书页上。", "The morning light fell across the open book.") }
        val lang = TextUtils.htmlEncode(language.ifBlank { "en" })
        val content = paragraphs.joinToString("") { "<p data-pid>${TextUtils.htmlEncode(it)}</p>" }
        ReaderTemplate.load(context).substringBefore("</head>").replace("<html lang=\"en\">", "<html lang=\"$lang\">") +
            "<style>#content{padding-block:10px}body{overflow-x:hidden}</style></head><body><div id='content'>$content</div></body></html>"
    }
    val script = remember(style) {
        val rule = quoteJs(ReaderTemplate.fontRule(style))
        "document.documentElement.style.cssText=" + quoteJs(ReaderTemplate.css(style)) +
            ";var f=document.getElementById('reader-font-face');if(f && f.textContent!==$rule)f.textContent=$rule;"
    }
    val height = (LocalConfiguration.current.screenHeightDp / 5).coerceIn(76, 150).dp
    key(document) {
        AndroidView(modifier = Modifier.fillMaxWidth().height(height), factory = { ctx ->
            WebView(ctx).apply {
                contentDescription = "排版预览"
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        (view.tag as? String)?.let { view.evaluateJavascript(it, null) }
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val uri = request.url
                        if (uri.host == BOOK_ASSET_HOST && uri.path?.startsWith("/reader-fonts/") == true) {
                            ReaderFonts.response(ctx, uri.lastPathSegment.orEmpty())?.let { return it }
                        }
                        return WebResourceResponse("text/plain", "UTF-8", "".byteInputStream())
                    }
                }
                loadDataWithBaseURL("https://$BOOK_ASSET_HOST/", document, "text/html", "utf-8", null)
            }
        }, onRelease = { it.destroy() }, update = { view ->
            if (view.tag != script) {
                view.tag = script
                view.evaluateJavascript(script, null)
            }
        })
    }
}
