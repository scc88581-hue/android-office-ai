package com.tools123.epubreader.core

object InlineMarkup {

    val KEEP: Set<String> = setOf(
        "em", "i", "strong", "b", "u", "s", "strike", "del", "sub", "sup", "small", "cite", "q",
        "span", "mark", "abbr", "code", "kbd", "var", "samp", "time", "ruby", "rt", "br",
    )

    private val TAG = Regex("</?([a-zA-Z][a-zA-Z0-9]*)\\b[^<>]*>")
    private val ESCAPED_TAG = Regex("&lt;(/?[a-zA-Z][a-zA-Z0-9]*)(?:\\s[^&<>]{0,80})?&gt;")

    fun hasMarkup(text: String): Boolean = TAG.containsMatchIn(text)

    fun tags(text: String): List<String> =
        TAG.findAll(text)
            .mapNotNull { match ->
                if (match.value.startsWith("</")) null else match.groupValues[1].lowercase()
            }
            .toList()

    fun onlyKeptTags(text: String): Boolean =
        TAG.findAll(text).all { match -> match.groupValues[1].lowercase() in KEEP }

    fun strip(text: String): String =
        TAG.replace(text) { match -> if (match.groupValues[1].lowercase() == "br") "\n" else "" }
            .replace(Regex("[ \t]*\n[ \t]*"), "\n")
            .trim()

    fun repair(source: String, translation: String): String {
        val wanted = tags(source)
        if (wanted.isEmpty()) return strip(translation)
        if (tags(translation) == wanted && onlyKeptTags(translation)) return translation
        val unescaped = unescapeTags(translation)
        if (tags(unescaped) == wanted && onlyKeptTags(unescaped)) return unescaped
        return strip(translation)
    }

    private fun unescapeTags(text: String): String =
        ESCAPED_TAG.replace(text) { match -> "<${match.groupValues[1]}>" }

    fun escapePlainText(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;")
}
