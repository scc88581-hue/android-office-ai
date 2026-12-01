package com.tools123.epubreader.core

/** Split only model input. The caller retains the original paragraph ID for storage and display. */
object ProsePieces {
    fun split(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + 700, text.length)
            if (end < text.length) {
                val floor = start + 280
                val boundary = (end - 1 downTo floor).firstOrNull { text[it] in ".!?。！？；;\n" }
                    ?: (end - 1 downTo floor).firstOrNull { text[it].isWhitespace() || text[it] in ",，、" }
                if (boundary != null) end = boundary + 1
                if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
                val tagStart = text.lastIndexOf('<', end - 1)
                if (tagStart > start && end - tagStart < 12 && text.indexOf('>', tagStart) in end..end+8) end = tagStart
            }
            result.add(text.substring(start, end))
            start = end
        }
        return result
    }
}
