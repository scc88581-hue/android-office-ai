package com.tools123.epubreader.data.document

object PdfLayout {

    const val LINES_PER_PAGE = 42
    const val CHARACTERS_PER_LINE = 38

    fun pages(text: String): List<List<String>> {
        val lines = wrap(text)
        if (lines.isEmpty()) return listOf(listOf(""))
        return lines.chunked(LINES_PER_PAGE)
    }

    fun wrap(text: String): List<String> {
        val lines = mutableListOf<String>()
        for (raw in text.replace("\r\n", "\n").split('\n')) {
            if (raw.isEmpty()) {
                lines += ""
                continue
            }
            var rest = raw
            while (rest.length > CHARACTERS_PER_LINE) {
                lines += rest.take(CHARACTERS_PER_LINE)
                rest = rest.drop(CHARACTERS_PER_LINE)
            }
            lines += rest
        }
        return lines
    }
}
