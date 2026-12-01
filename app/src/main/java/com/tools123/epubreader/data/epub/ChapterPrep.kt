package com.tools123.epubreader.data.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser

data class PreparedChapter(
    val html: String,
    val plainText: String,
    val pidCount: Int,
    val language: String? = null,
    val direction: String? = null,
    val writingMode: String? = null,
)

object ChapterPrep {

    private val BLOCK_TAGS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
        "li", "blockquote", "dd", "dt", "figcaption", "td", "th", "pre",
    )

    private val STRIPPED_TAGS = "script, iframe, object, embed, form, input, button, base"

    fun prepare(rawXhtml: String, bookLanguage: String? = null, stylesheet: (String) -> String? = { null }): PreparedChapter {
        val doc = parse(rawXhtml)
        val writingMode = ChapterWritingMode.read(doc, stylesheet)
        sanitize(doc)
        doc.select("[data-pid]").removeAttr("data-pid")
        val body = doc.body() ?: doc.appendElement("body")
        for (element in doc.getAllElements()) {
            if (!element.hasAttr("lang") && element.hasAttr("xml:lang")) {
                element.attr("lang", element.attr("xml:lang"))
            }
        }
        val roots = listOfNotNull(body, doc.selectFirst("html"))
        val language = roots.firstNotNullOfOrNull { com.tools123.epubreader.core.ContentLanguage.tag(it.attr("lang")) }
        val direction = roots.firstNotNullOfOrNull { it.attr("dir").lowercase().takeIf { dir -> dir in setOf("ltr", "rtl", "auto") } }
        if ("《" in rawXhtml || "［＃" in rawXhtml) AozoraText.apply(body, language ?: bookLanguage)
        var counter = 0
        for (element in body.getAllElements()) {
            if (element.tagName() in BLOCK_TAGS &&
                (element.text().isNotBlank() || element.hasClass("aozora-page-break")) &&
                !hasDescendantBlock(element)
            ) {
                element.attr("data-pid", "p$counter")
                counter++
            }
        }
        val plainText = proseText(body)
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return PreparedChapter(body.html().trim(), plainText, counter, language, direction, writingMode)
    }

    fun proseText(element: org.jsoup.nodes.Element): String {
        if (element.selectFirst("rt, rp") == null) return element.text()
        val copy = element.clone()
        copy.select("rt, rp").remove()
        return copy.text()
    }

    private fun parse(rawXhtml: String): Document {
        val doc = Jsoup.parse(rawXhtml, "", Parser.xmlParser())
        val body = doc.body() ?: doc.appendElement("body")
        val parsed = if (body.text().isBlank() && doc.text().isNotBlank()) {
            Jsoup.parse(rawXhtml, "", Parser.htmlParser())
        } else {
            doc
        }
        parsed.outputSettings()
            .prettyPrint(false)
            .syntax(Document.OutputSettings.Syntax.xml)
        return parsed
    }

    private fun hasDescendantBlock(element: org.jsoup.nodes.Element): Boolean =
        element.getAllElements().any { it !== element && it.tagName() in BLOCK_TAGS }

    private fun sanitize(doc: Document) {
        doc.select(STRIPPED_TAGS).remove()
        doc.select("link[rel=stylesheet]").remove()
        for (meta in doc.select("meta")) {
            if (meta.attr("http-equiv").equals("refresh", ignoreCase = true)) {
                meta.remove()
            }
        }
        for (element in doc.getAllElements()) {
            val keys = element.attributes().asList().map { it.key }
            for (key in keys) {
                if (key.lowercase().startsWith("on")) {
                    element.removeAttr(key)
                }
            }
            for (name in listOf("href", "xlink:href")) {
                if (element.attr(name).trim().lowercase().startsWith("javascript:")) {
                    element.removeAttr(name)
                }
            }
        }
    }
}
