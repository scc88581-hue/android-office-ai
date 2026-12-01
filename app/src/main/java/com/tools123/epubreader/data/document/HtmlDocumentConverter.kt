package com.tools123.epubreader.data.document

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

object HtmlDocumentConverter {

    private val LEAF_BLOCKS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
        "li", "blockquote", "dd", "dt", "figcaption", "td", "th", "pre",
    )

    private val HEADING_LEVELS = mapOf("h1" to 1, "h2" to 2, "h3" to 3, "h4" to 4, "h5" to 5, "h6" to 6)

    fun convert(source: String): ParsedContent {
        val document = Jsoup.parse(source)
        val body = document.body() ?: return ParsedContent(null, null, null, emptyList())
        body.select("script, style, iframe, object, embed, form, input, button, base, noscript").remove()

        val blocks = mutableListOf<SourceBlock>()
        collect(body, blocks)

        val declaredLanguage = body.closest("[lang], [xml:lang]")?.let { it.attr("lang").ifBlank { it.attr("xml:lang") } }
        val metaLanguage = document.selectFirst("meta[http-equiv=content-language]")?.attr("content")
        val title = document.title()?.takeIf { it.isNotBlank() }
            ?: document.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
        val author = document.selectFirst("meta[name=author]")?.attr("content")?.takeIf { it.isNotBlank() }

        return ParsedContent(title, author, declaredLanguage ?: metaLanguage, blocks)
    }

    private fun collect(element: Element, blocks: MutableList<SourceBlock>) {
        if (element.tagName() in LEAF_BLOCKS && !hasDescendantBlock(element)) {
            appendLeaf(element, blocks)
            return
        }
        val loose = StringBuilder()
        fun flush() {
            val text = loose.toString().replace(Regex("\\s+"), " ").trim()
            loose.clear()
            if (text.isNotEmpty()) blocks += DocumentBlocks.text(text)
        }
        for (node in element.childNodes()) {
            when (node) {
                is TextNode -> loose.append(node.text())
                is Element -> {
                    flush()
                    collect(node, blocks)
                }
            }
        }
        flush()
    }

    private fun appendLeaf(element: Element, blocks: MutableList<SourceBlock>) {
        if (element.text().isBlank() && element.selectFirst("img") == null) return
        val language = element.closest("[lang], [xml:lang]")?.let {
            com.tools123.epubreader.core.ContentLanguage.tag(it.attr("lang").ifBlank { it.attr("xml:lang") })
        }
        val direction = element.closest("[dir]")?.attr("dir")?.takeIf { it in setOf("auto", "ltr", "rtl") }
        val attrs = language?.let { " lang=\"$it\"" }.orEmpty() + direction?.let { " dir=\"$it\"" }.orEmpty()
        val level = HEADING_LEVELS[element.tagName()]
        if (level != null) {
            blocks += SourceBlock(
                headingLevel = level,
                html = "<h$level$attrs>${element.html()}</h$level>",
                headingText = element.text().trim(),
            )
            return
        }
        val tag = if (element.tagName() == "td" || element.tagName() == "th") "p" else element.tagName()
        blocks += DocumentBlocks.paragraph("<$tag$attrs>${withImagesKept(element)}</$tag>")
    }

    private fun hasDescendantBlock(element: Element): Boolean =
        element.getAllElements().any { it !== element && it.tagName() in LEAF_BLOCKS }

    private fun withImagesKept(element: Element): String {
        val images = element.select("img")
        if (images.isEmpty()) return element.html()
        val copy = element.clone()
        for (image in copy.select("img")) {
            val src = image.attr("src").trim()
            if (!src.startsWith("data:image/")) image.remove()
        }
        return copy.html()
    }
}
