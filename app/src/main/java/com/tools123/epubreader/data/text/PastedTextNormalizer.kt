package com.tools123.epubreader.data.text

/** Conservative plain-text repair: lack of layout metadata must not erase document structure. */
object PastedTextNormalizer {
    private val marker = Regex("^(?:#{1,6}\\s|[-*+•●▪]\\s|(?:\\d+|[a-zA-Z])[.)、]\\s*|[（(]?[一二三四五六七八九十]+[）)、.]|第.{1,12}[章节篇部]|>|```|~~~|[-=_*]{3,}\\s*$)")
    private val titleWords = Regex("^(?:chapter|section|part|appendix)\\b", RegexOption.IGNORE_CASE)
    private val terminal = Regex("[.!?。！？；;：:…][\\\"'”’）)]*$")
    private fun cjk(c: Char) = c in '\u3400'..'\u9fff' || c in '\u3040'..'\u30ff' || c in '\uac00'..'\ud7af'
    private fun protected(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty() || line.first().isWhitespace() || marker.containsMatchIn(t) || titleWords.containsMatchIn(t)) return true
        if ('\t' in t || '|' in t || "  " in t || t.any { it in "{};=" }) return true
        if (t.any(::cjk) && t.length <= 12 && t.none { it in "，、。！？" }) return true
        val words = t.split(' ')
        return t.length <= 80 && t.none { it in ",，。.!?" } &&
            words.all { word -> word.firstOrNull()?.isUpperCase() == true }
    }

    fun merge(raw: String): String {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val result = StringBuilder()
        var fence: String? = null
        var previousProtected = true
        for ((index, line) in lines.withIndex()) {
            val t = line.trim()
            val fenceMarker = listOf("```", "~~~").firstOrNull { t.startsWith(it) }
            val blocked = fence != null || fenceMarker != null || protected(line)
            if (index > 0) {
                val before = lines[index - 1].trimEnd()
                val enoughText = before.length >= if (before.any(::cjk)) 18 else 24
                val continuation = t.firstOrNull()?.let { it.isLowerCase() || cjk(it) } == true
                if (!previousProtected && !blocked && enoughText && continuation && !terminal.containsMatchIn(before)) {
                    while (result.isNotEmpty() && result.last() == ' ') result.setLength(result.length - 1)
                    // Only soft hyphens explicitly encode discretionary word breaks.
                    // Ordinary '-' may belong to a compound word: preserve it.
                    if (result.lastOrNull() == '\u00ad') result.setLength(result.length - 1)
                    else if (result.lastOrNull() != '-' && !(before.lastOrNull()?.let(::cjk) == true && t.firstOrNull()?.let(::cjk) == true)) result.append(' ')
                } else result.append('\n')
            }
            result.append(line)
            previousProtected = blocked
            if (fenceMarker != null) fence = if (fence == fenceMarker) null else fence ?: fenceMarker
        }
        return result.toString()
    }
}
