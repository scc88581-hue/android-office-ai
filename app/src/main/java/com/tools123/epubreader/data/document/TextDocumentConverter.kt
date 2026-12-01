package com.tools123.epubreader.data.document

/** Bounded paragraphs keep long TXT novels cheap to lay out, select and translate. */
object TextDocumentConverter {
    internal const val MAX_PARAGRAPH_CHARS = 2000
    private val chinese = Regex("""^(?:正文\s+)?第\s*[0-9０-９〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,16}\s*[章回卷节篇集部](?:\s.*|[：:、.．].*|[^，。！？!?；;]{0,32})$""")
    private val english = Regex("""^(chapter|book|part)\s+(?:\d+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty)(?:\s.*|[.:：—-].*)?$""", RegexOption.IGNORE_CASE)
    private val special = Regex("""^(序章|序言|序|楔子|前言|引言|后记|尾声|终章|结语|附录|致谢|番外)(?:\s+.{1,40}|[：:、].{1,40}|[一二三四五六七八九十0-9]{1,4})?$""")
    private val numbered = Regex("""^[0-9０-９]{1,5}[、.．]\s*[^，。！？!?；;]{1,32}$""")

    fun convert(text: String): List<SourceBlock> {
        val blocks = mutableListOf<SourceBlock>()
        val paragraph = StringBuilder()
        fun emit() {
            if (paragraph.isNotEmpty()) {
                blocks += DocumentBlocks.text(paragraph.toString())
                paragraph.setLength(0)
            }
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) { emit(); continue }
            if (isHeading(line)) { emit(); blocks += DocumentBlocks.heading(1, line); continue }
            // Chinese novels use one physical line per paragraph; join hard-wrapped English.
            if (paragraph.isNotEmpty() && (raw.firstOrNull()?.isWhitespace() == true ||
                    line.any(::isCjk) || paragraph.any(::isCjk))) emit()
            var offset = 0
            while (offset < line.length) {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                val room = MAX_PARAGRAPH_CHARS - paragraph.length
                if (room < 2) { emit(); continue }
                var end = minOf(line.length, offset + room)
                if (end < line.length) {
                    val boundary = (end - 1 downTo maxOf(offset, end - 200)).firstOrNull {
                        line[it] in "。！？.!?；; "
                    }
                    if (boundary != null) end = boundary + 1
                    if (end > offset && Character.isHighSurrogate(line[end - 1])) end--
                }
                paragraph.append(line, offset, end)
                offset = end
                if (offset < line.length) emit()
            }
        }
        emit()
        return blocks
    }

    internal fun isHeading(line: String): Boolean {
        if (line.length > 80 || line.isBlank() || line.last() in "。！？，；") return false
        val value = line.removeSurrounding("【", "】").removeSurrounding("[", "]").trim()
        return chinese.matches(value) || english.matches(value) || special.matches(value) || numbered.matches(value)
    }

    private fun isCjk(c: Char): Boolean = c.code in 0x3400..0x9FFF ||
        c.code in 0x3040..0x30FF || c.code in 0xAC00..0xD7AF
}
