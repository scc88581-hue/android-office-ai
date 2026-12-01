package com.tools123.epubreader.data.epub

import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** Interpret only recognised Aozora ruby. Preserve unfamiliar editorial instructions verbatim. */
internal object AozoraText {
    private val ruby = Regex("""(?:｜([^｜《》［］\s]{1,60})|([\p{sc=Han}々ヶ]{1,40}))《([\p{sc=Hiragana}\p{sc=Katakana}ー・]{1,60})》""")

    private val emphasis = Regex("""([^［］\s]{1,64})［＃「([^「」]{1,64})」に傍点］""")
    private val breaks = setOf("［＃改ページ］", "［＃改丁］", "［＃改見開き］")

    fun apply(body: Element, bookLanguage: String?) {
        for (element in body.getAllElements().toList()) {
            if (element.closest("ruby, pre, code, samp, kbd, textarea, style, script") != null) continue
            val language = (element.closest("[lang]")?.attr("lang") ?: bookLanguage)?.substringBefore('-')?.lowercase()
            for (node in element.textNodes()) {
                val text = node.wholeText
                if (language == "ja" && element.normalName() == "p" && element.childNodeSize() == 1 && text.trim() in breaks) {
                    element.addClass("aozora-page-break")
                    node.text("")
                    continue
                }
                if ('《' !in text) continue
                var cursor = 0
                for (match in ruby.findAll(text)) {
                    if (language != "ja" && !(language in setOf(null, "und") && match.groups[1] != null)) continue
                    node.before(TextNode(text.substring(cursor, match.range.first)))
                    val base = match.groupValues[1].ifEmpty { match.groupValues[2] }
                    val annotation = Element("ruby").attr("lang", "ja").appendText(base)
                    annotation.appendElement("rt").text(match.groupValues[3])
                    node.before(annotation)
                    cursor = match.range.last + 1
                }
                if (cursor > 0) node.text(text.substring(cursor))
            }
            if (language == "ja") for (node in element.textNodes()) {
                val text = node.wholeText
                if ("に傍点］" in text) {
                    var end = 0
                    for (mark in emphasis.findAll(text)) {
                        val target = mark.groupValues[2]
                        if (!mark.groupValues[1].endsWith(target)) continue
                        val start = mark.range.first + mark.groupValues[1].length - target.length
                        node.before(TextNode(text.substring(end, start)))
                        node.before(Element("span").addClass("aozora-emphasis").text(target))
                        end = mark.range.last + 1
                    }
                    if (end > 0) node.text(text.substring(end))
                }
            }
        }
    }
}
