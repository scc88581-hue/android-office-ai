package com.tools123.epubreader.data.epub

import org.jsoup.nodes.Document

internal object ChapterWritingMode {
    private val declaration = Regex("""(?:^|;)\s*(?:-(?:epub|webkit)-)?writing-mode\s*:\s*(vertical-rl|vertical-lr|horizontal-tb)\s*(?:!important\s*)?(?=;|$)""", RegexOption.IGNORE_CASE)
    private val rules = Regex("""([^{}]+)\{([^{}]+)\}""")
    private val comments = Regex("""(?s)/\*.*?\*/""")
    private val simpleRoot = Regex("""(?:html|body|:root)?(?:[.#][\w-]+)*""")

    fun read(doc: Document, stylesheet: (String) -> String?): String? {
        val roots = listOfNotNull(doc.selectFirst("html"), doc.selectFirst("body"))
        var inherited: String? = null
        val styles = doc.select("head style, head link[rel=stylesheet]").mapNotNull {
            if (it.normalName() == "style") it.data().ifBlank { it.html() } else stylesheet(it.attr("href"))
        }
        for (root in roots) {
            var specificity = -1
            for (css in styles) for (rule in rules.findAll(comments.replace(css, ""))) {
                val mode = declaration.findAll(rule.groupValues[2]).lastOrNull()?.groupValues?.get(1) ?: continue
                for (selector in rule.groupValues[1].split(',').map(String::trim)) {
                    if (selector.isEmpty() || !simpleRoot.matches(selector) || !root.isMatchRoot(selector)) continue
                    val weight = selector.count { it == '#' } * 100 + selector.count { it == '.' || it == ':' } * 10 +
                        if (selector.startsWith("html") || selector.startsWith("body")) 1 else 0
                    if (weight >= specificity) { inherited = mode.lowercase(); specificity = weight }
                }
            }
            declaration.findAll(root.attr("style")).lastOrNull()?.let { inherited = it.groupValues[1].lowercase() }
        }
        return inherited
    }

    private fun org.jsoup.nodes.Element.isMatchRoot(selector: String) =
        if (selector == ":root") normalName() == "html" else runCatching { this.`is`(selector) }.getOrDefault(false)
}
