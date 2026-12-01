package com.tools123.epubreader.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.ui.design.*

internal fun resultUrls(text: String): List<Pair<IntRange, String>> =
    Regex("(?:https?://|www\\.)[^\\s<>\"，。；！？、（）]+", RegexOption.IGNORE_CASE).findAll(text).mapNotNull {
        val raw = it.value.trimEnd('.', ',', ';', '!', '?', ')', ']', '}', '：', '”', '’')
        val url = if (raw.startsWith("www.", true)) "https://$raw" else raw
        val valid = runCatching { java.net.URI(url).host?.contains('.') == true }.getOrDefault(false)
        if (valid) (it.range.first until it.range.first + raw.length) to url else null
    }.toList()

internal fun copyResult(context: Context, label: String, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}

@Composable
internal fun LinkedResult(text: String, onOpenUrl: (String) -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val content = remember(text, color) { buildAnnotatedString {
        append(text)
        resultUrls(text).forEach { (range, url) ->
            addStringAnnotation("url", url, range.first, range.last + 1)
            addStyle(SpanStyle(color = color, textDecoration = TextDecoration.Underline), range.first, range.last + 1)
        }
    } }
    ClickableText(text = content, style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), onClick = { offset ->
        content.getStringAnnotations("url", offset, offset).firstOrNull()?.let { onOpenUrl(it.item) }
    })
}

@Composable
internal fun CodeResultPage(bytes: ByteArray, state: TranslateToolsUiState, onBack: () -> Unit, onOpenUrl: (String) -> Unit) {
    BackHandler(onBack = onBack)
    val image = remember(bytes) { decodeForCrop(bytes)?.asImageBitmap() }
    var selected by remember(state.codes) { mutableStateOf(if (state.codes.size == 1) 0 else null) }
    val context = LocalContext.current
    Tools123Page(topBar = { Tools123BackBar(title = "二维码 / 条码", onBack = onBack) }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(designMetrics().gutter), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (state.busy) "正在识别…" else if (state.codes.size > 1) "发现 ${state.codes.size} 个码，请点击图片上的圆点选择" else "识别结果")
            BoxWithConstraints(Modifier.fillMaxWidth().height(420.dp).background(Color.Black)) {
                if (image != null) {
                    Image(image, contentDescription = "待识别图片", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    val fit = minOf(maxWidth.value / image.width, maxHeight.value / image.height)
                    val w = image.width * fit
                    val h = image.height * fit
                    val left = (maxWidth.value - w) / 2
                    val top = (maxHeight.value - h) / 2
                    if (state.codes.size > 1) state.codes.forEachIndexed { index, hit ->
                        Box(Modifier.offset((left + hit.centerX * w - 24).coerceIn(0f, (maxWidth.value - 48).coerceAtLeast(0f)).dp,
                            (top + hit.centerY * h - 24).coerceIn(0f, (maxHeight.value - 48).coerceAtLeast(0f)).dp)
                            .size(48.dp).background(if (selected == index) MaterialTheme.colorScheme.primary else Color(0xFF167D55), CircleShape)
                            .border(3.dp, Color.White, CircleShape).clickable { selected = index }, contentAlignment = Alignment.Center) {
                            Text("${index + 1}", color = Color.White, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            selected?.let { index -> state.codes.getOrNull(index)?.let { hit ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("码 ${index + 1} · ${hit.format}")
                    Tools123TextButton("复制", onClick = { copyResult(context, "扫码结果", hit.text) })
                }
                LinkedResult(hit.text, onOpenUrl)
            } }
        }
    }
}
