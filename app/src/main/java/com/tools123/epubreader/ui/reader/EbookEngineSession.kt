package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.data.repo.ChapterPayload
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal enum class PageTurnMode(private val labelRes: Int) {
    SCROLL(com.tools123.epubreader.R.string.pageturnmode_scroll), SLIDE(com.tools123.epubreader.R.string.pageturnmode_slide), COVER(com.tools123.epubreader.R.string.pageturnmode_cover);
    val label get() = com.tools123.epubreader.ui.i18n.uiText(labelRes)
}

internal data class EngineChapter(val payload: ChapterPayload, val translations: Map<String, String>, val language: String? = null, val targetLanguage: String = "und")

/** Resource adapter only. Prose owns the document window, layout, scrolling and navigation. */
internal class EbookEngineSession(
    val bookId: String,
    val chapters: List<ChapterEntity>,
    private val template: String,
    @Volatile var style: ReadingStyle,
    @Volatile var mode: TranslationMode,
    private val language: String,
    private val labels: Map<String, String>,
    val turnMode: PageTurnMode = PageTurnMode.SCROLL,
    private val progression: String = "ltr",
    val verticalWriting: Boolean = false,
    private val chapter: suspend (Int) -> EngineChapter,
) {
    fun chapterUrl(index: Int) = "https://$BOOK_ASSET_HOST/engine-chapter/$bookId/$index.html"

    fun manifest(): JSONObject {
        val flow = if (turnMode == PageTurnMode.SCROLL) "scrolled-continuous" else "paginated"
        val items = JSONArray()
        chapters.forEachIndexed { index, chapter ->
            items.put(JSONObject().put("id", index.toString()).put("index", index)
                .put("href", chapterUrl(index)).put("containerUri", chapter.href)
                .put("mediaType", "text/html").put("renditionFlow", flow))
        }
        return JSONObject().put("filename", bookId).put("title", bookId)
            .put("mediaType", "application/epub+zip").put("renditionLayout", "reflowable")
            .put("renditionFlow", flow).put("renditionSpread", "none")
            .put("readingDirection", progression).put("spineItems", items).put("items", items)
    }

    fun chapterHtml(index: Int): String {
        require(index in chapters.indices)
        val data = runBlocking { chapter(index) }
        val displayMode = mode
        val source = ReaderChapterHtml.wrap(index, chapters[index].href, data.payload.html)
        val content = if (displayMode == TranslationMode.ORIGINAL || data.translations.isEmpty()) source else {
            val doc = Jsoup.parseBodyFragment(source)
            doc.outputSettings().prettyPrint(false)
            for (paragraph in doc.select("[data-pid]")) {
                val pid = paragraph.attr("data-pid")
                val key = ReaderChapterHtml.parse(pid)?.second ?: continue
                val translation = data.translations[key]?.takeIf { it.isNotBlank() } ?: continue
                val prose = displayMode == TranslationMode.TRANSLATION
                val tag = paragraph.normalName().takeIf { prose && it in proseTags } ?: "div"
                val block = Element(tag).addClass("tr-block").attr("data-for", pid).attr("lang", data.targetLanguage).attr("dir", "auto").text(translation)
                if (prose) {
                    paragraph.addClass("tr-hidden")
                    block.attr("data-reader-prose", "")
                    for (attribute in listOf("align", "colspan", "rowspan", "value")) {
                        if (paragraph.hasAttr(attribute)) block.attr(attribute, paragraph.attr(attribute))
                    }
                }
                paragraph.after(block)
            }
            doc.body().html()
        }
        return ReaderTemplate.render(template, content,
            style, data.language ?: language, labels, textSelect = true, mode = jsMode(displayMode),
            targetLanguage = data.targetLanguage, direction = data.payload.direction, writingMode = data.payload.writingMode)
            .replace(Regex("<meta name=\"viewport\"[^>]*>"), "")
            .replace("<head>", "<head><base href=\"${data.payload.baseUrl.replace("&", "&amp;").replace("\"", "&quot;")}\"/>")
            .replace("<script>", "<script>window.readerEngineChapter=$index;")
            .replace("</head>", if (turnMode == PageTurnMode.SCROLL) """<style>
                html,html body{touch-action:pan-y!important;overscroll-behavior:auto}
                html body{height:auto!important;min-height:0!important;width:100%!important;margin:0!important;
                  columns:auto!important;column-width:auto!important;column-count:auto!important;overflow:visible!important;
                  background:var(--bg)!important;color:var(--fg)!important}
                #content{padding-top:8px;padding-bottom:24px}
                </style></head>""" else """<style>html,html body{touch-action:none!important}#content{padding-block:12px}
                #content img{max-height:85vh;object-fit:contain}</style></head>""")
    }

    private companion object {
        val proseTags = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "dt", "dd",
            "blockquote", "pre", "figcaption", "td", "th", "div")
    }
}
