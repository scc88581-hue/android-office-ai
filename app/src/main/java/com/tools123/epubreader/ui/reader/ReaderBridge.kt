package com.tools123.epubreader.ui.reader

import android.content.Context
import android.webkit.JavascriptInterface
import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.ui.theme.ReaderColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed interface ReaderEvent {
    data object Ready : ReaderEvent

    data object ContentTap : ReaderEvent
    data object SelectionDismissed : ReaderEvent
    data class ParagraphTap(val pid: String) : ReaderEvent
    data class BookPage(val label: String) : ReaderEvent
    data class ScrollProgress(val ratio: Float) : ReaderEvent
    data class LinkClick(val href: String) : ReaderEvent
    data class ImageClick(val source: String) : ReaderEvent
    data class Selection(
        val startPid: String,
        val startOffset: Int,
        val endPid: String,
        val endOffset: Int,
        val text: String,
    ) : ReaderEvent

    data class CurrentPid(val pid: String) : ReaderEvent

    data class VisiblePages(val pids: List<String>) : ReaderEvent

    data object ScrollRush : ReaderEvent

    data object ChapterEnd : ReaderEvent

    data object ChapterStart : ReaderEvent

    data class ActiveChapter(val index: Int) : ReaderEvent

    data class WordTap(
        val text: String,
        val startPid: String,
        val startOffset: Int,
        val endPid: String,
        val endOffset: Int,
        val x: Float,
        val y: Float,
        val noteId: String,
    ) : ReaderEvent
}

class ReaderBridge(private val onEvent: (ReaderEvent) -> Unit) {

    @JavascriptInterface
    fun onReady(ignored: String?) = onEvent(ReaderEvent.Ready)

    @JavascriptInterface
    fun onContentTap(ignored: String?) = onEvent(ReaderEvent.ContentTap)

    @JavascriptInterface
    fun onSelectionDismissed(ignored: String?) = onEvent(ReaderEvent.SelectionDismissed)

    @JavascriptInterface
    fun onParagraphTap(pid: String?) = onEvent(ReaderEvent.ParagraphTap(pid.orEmpty()))

    @JavascriptInterface
    fun onBookPage(label: String?) {
        if (label != null && label.length <= 21 && label.matches(Regex("[1-9][0-9]*/[1-9][0-9]*")))
            onEvent(ReaderEvent.BookPage(label))
    }

    @JavascriptInterface
    fun onScrollProgress(ratio: String?) =
        onEvent(ReaderEvent.ScrollProgress(ratio?.toFloatOrNull() ?: 0f))

    @JavascriptInterface
    fun onLinkClick(href: String?) = onEvent(ReaderEvent.LinkClick(href.orEmpty()))

    @JavascriptInterface
    fun onImageClick(source: String?) = onEvent(ReaderEvent.ImageClick(source.orEmpty()))

    @JavascriptInterface
    fun onSelection(payload: String?) = onEvent(SelectionParser.parse(payload))

    @JavascriptInterface
    fun onCurrentPid(pid: String?) = onEvent(ReaderEvent.CurrentPid(pid.orEmpty()))

    @JavascriptInterface
    fun onVisible(payload: String?) = onEvent(VisiblePagesParser.parse(payload))

    @JavascriptInterface
    fun onScrollRush(ignored: String?) = onEvent(ReaderEvent.ScrollRush)

    @JavascriptInterface
    fun onChapterEnd(ignored: String?) = onEvent(ReaderEvent.ChapterEnd)

    @JavascriptInterface
    fun onChapterStart(ignored: String?) = onEvent(ReaderEvent.ChapterStart)

    @JavascriptInterface
    fun onActiveChapter(index: String?) = onEvent(ReaderEvent.ActiveChapter(index?.toIntOrNull() ?: -1))

    @JavascriptInterface
    fun onWordTap(payload: String?) = onEvent(WordTapParser.parse(payload))
}

object VisiblePagesParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(payload: String?): ReaderEvent.VisiblePages {
        if (payload.isNullOrBlank()) return ReaderEvent.VisiblePages(emptyList())
        return runCatching {
            val array = json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonArray
            ReaderEvent.VisiblePages(
                array.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) },
            )
        }.getOrDefault(ReaderEvent.VisiblePages(emptyList()))
    }
}

object WordTapParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(payload: String?): ReaderEvent.WordTap {
        val empty = ReaderEvent.WordTap("", "", 0, "", 0, 0f, 0f, "")
        if (payload.isNullOrBlank()) return empty
        return runCatching {
            val obj = json.parseToJsonElement(payload) as JsonObject
            fun str(key: String) = (obj[key] as? JsonPrimitive)?.content.orEmpty()
            fun int(key: String) = str(key).toIntOrNull() ?: 0
            ReaderEvent.WordTap(
                text = str("text"),
                startPid = str("startPid"),
                startOffset = int("startOffset"),
                endPid = str("endPid"),
                endOffset = int("endOffset"),
                x = str("x").toFloatOrNull() ?: 0f,
                y = str("y").toFloatOrNull() ?: 0f,
                noteId = str("noteId"),
            )
        }.getOrDefault(empty)
    }
}

object SelectionParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(payload: String?): ReaderEvent.Selection {
        val empty = ReaderEvent.Selection("", 0, "", 0, "")
        if (payload.isNullOrBlank()) return empty
        return runCatching {
            val obj = json.parseToJsonElement(payload) as JsonObject
            fun str(key: String) = (obj[key] as? JsonPrimitive)?.content.orEmpty()
            fun int(key: String) = str(key).toIntOrNull() ?: 0
            ReaderEvent.Selection(
                startPid = str("startPid"),
                startOffset = int("startOffset"),
                endPid = str("endPid"),
                endOffset = int("endOffset"),
                text = str("text"),
            )
        }.getOrDefault(empty)
    }
}

object ReaderChapterHtml {
    // WebView parses chapters as HTML, where <a id="..."/> leaves the anchor open.
    private val emptyAnchor = Regex("""(<a(?=[\s/])(?:[^>'"/]|"[^"]*"|'[^']*'|/(?!>))*)/>""", RegexOption.IGNORE_CASE)
    private val pidAttr = Regex("""data-pid="(p\d+)"""")
    private val domPid = Regex("""^i(\d+):(p\d+)$""")

    fun domPid(index: Int, pid: String?): String {
        val raw = pid.orEmpty()
        if (raw.isEmpty() || domPid.matches(raw)) return raw
        return "i$index:$raw"
    }

    fun parse(pid: String): Pair<Int, String>? {
        val match = domPid.matchEntire(pid) ?: return null
        return match.groupValues[1].toInt() to match.groupValues[2]
    }

    fun wrap(index: Int, href: String, html: String): String {
        val scoped = pidAttr.replace(emptyAnchor.replace(html) { "${it.groupValues[1]}></a>" }) { "data-pid=\"i$index:${it.groupValues[1]}\"" }
        val safe = href.replace("&", "&amp;").replace("\"", "&quot;")
        return "<section class=\"reader-chapter\" data-index=\"$index\" data-href=\"$safe\">$scoped</section>"
    }
}

object ReaderTemplate {

    val palette: Map<ReaderTheme, Pair<String, String>>
        get() = ReaderColors.palette

    fun load(context: Context): String =
        context.assets.open("reader.html").bufferedReader().use { it.readText() }

    fun fontRule(style: ReadingStyle): String {
        val font = style.customFont.takeIf { ReaderFonts.validId(it) }
        return font?.let { "@font-face{font-family:ReaderCustom;src:url('https://$BOOK_ASSET_HOST/reader-fonts/$it');font-display:swap}" }.orEmpty()
    }

    fun css(style: ReadingStyle): String {
        val colors = ReaderColors.resolve(style)

        val fallback = if (style.serif) "serif" else "sans-serif"
        val family = if (!ReaderFonts.validId(style.customFont)) fallback else "ReaderCustom,$fallback"
        val japanese = family.replace(fallback, if (style.serif) "Noto Serif CJK JP,serif" else "Noto Sans CJK JP,sans-serif")
        return "--fs:${style.fontSizeSp}px;--lh:${style.lineHeight};" +
            "--bg:${colors.bg};--fg:${colors.fg};--tr-bg:${colors.trBg};--link:${colors.link};" +
            "--reader-japanese-font:$japanese;--font:$family;--ls:${style.letterSpacing}px;" +
            "--pg:${style.paragraphGap}em;--margin:${style.horizontalMargin}px;--english-indent:${if (style.englishIndent) 2 else 0}em;--indent:${if (style.paragraphIndent) 2 else 0}em;"
    }

    fun render(
        template: String,
        chapterBodyHtml: String,
        style: ReadingStyle,
        languageTag: String,
        labels: Map<String, String>,
        textSelect: Boolean = false,
        pageZoom: Boolean = false,
        mode: String = "parallel",
        targetLanguage: String = "und",
        direction: String? = null,
        writingMode: String? = null,
    ): String {
        val lang = com.tools123.epubreader.core.ContentLanguage.tag(languageTag) ?: "und"
        val target = com.tools123.epubreader.core.ContentLanguage.tag(targetLanguage) ?: "und"
        val dir = direction?.takeIf { it in setOf("ltr", "rtl", "auto") } ?: when (lang.substringBefore('-')) {
            "ar", "he", "fa", "ur", "yi" -> "rtl"
            else -> "auto"
        }
        val flow = writingMode?.takeIf { it in setOf("vertical-rl", "vertical-lr", "horizontal-tb") }
            ?.let { "writing-mode:$it;" }.orEmpty()
        return template
            .replace("/*CUSTOM_FONT*/", fontRule(style))
            .replace("<html lang=\"en\">", "<html lang=\"$lang\" dir=\"$dir\" data-target-lang=\"$target\" style=\"${css(style)}$flow\">")
            .replace("var tapToTurn = false;", "var tapToTurn = ${style.tapToTurn};")
            .replace("var UI = {};", "var UI = ${jsMapLiteral(labels)};")
            .replace("var mode = 'parallel';", "var mode = ${quoteJs(mode)};")
            .replace("var textSelect = false;", "var textSelect = $textSelect;")
            .replace("var pageZoom = false;", "var pageZoom = $pageZoom;")
            .replace("<!--CONTENT-->", chapterBodyHtml)
    }
}
