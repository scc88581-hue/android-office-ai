package com.tools123.epubreader.data.epub

import com.tools123.epubreader.core.BlockKind
import com.tools123.epubreader.core.InlineMarkup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

data class MarkedUnit(val plain: String, val markup: String?, val breaks: Int, val kind: BlockKind) {

    val promptText: String
        get() = markup ?: plain
}

object MarkedText {

    private const val NBSP = 160

    fun of(element: Element): MarkedUnit {
        val out = StringBuilder()
        walk(element, out)
        val marked = spaces(out.toString())
        val plain = spaces(element.text().replace(Char(NBSP), ' '))
        val markup = marked.takeIf {
            InlineMarkup.hasMarkup(it) && InlineMarkup.onlyKeptTags(it) && InlineMarkup.tags(it).isNotEmpty()
        }
        val breaks = element.getElementsByTag("br").size
        val kind = BlockKind.detect(
            tag = element.tagName(),
            text = plain,
            marks = element.className() + " " + element.id(),
            lineBreaks = breaks,
        )
        return MarkedUnit(plain = plain, markup = markup, breaks = breaks, kind = kind)
    }

    private fun spaces(value: String): String = value.replace(Regex("\\s+"), " ").trim()

    private fun walk(node: Element, out: StringBuilder) {
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> out.append(InlineMarkup.escapePlainText(collapse(child.text())))
                is Element -> {
                    val tag = child.tagName().lowercase()
                    when {
                        tag == "br" -> out.append("<br>")
                        tag in InlineMarkup.KEEP -> {
                            out.append('<').append(tag).append('>')
                            walk(child, out)
                            out.append("</").append(tag).append('>')
                        }
                        else -> walk(child, out)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun collapse(value: String): String = value.replace(Regex("\\s+"), " ")
}
