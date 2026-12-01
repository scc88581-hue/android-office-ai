package com.tools123.epubreader.data.offline

object OfflineBatchFormat {

    const val MAX_SEGMENTS = 5

    const val MAX_CHARS = 700

    private const val MAX_GLOSSARY_LINES = 40

    private val NUMBERED = Regex("^\\s*(\\d{1,3})\\s*[.:)、）]?\\s*(.*)$")

    fun groups(items: List<Pair<String, String>>, maxSegments: Int = MAX_SEGMENTS): List<List<Pair<String, String>>> {
        val out = mutableListOf<List<Pair<String, String>>>()
        var current = mutableListOf<Pair<String, String>>()
        var chars = 0
        items.forEach { item ->
            val length = item.second.length
            if (current.isNotEmpty() && (current.size >= maxSegments || chars + length > MAX_CHARS)) {
                out += current
                current = mutableListOf()
                chars = 0
            }
            current += item
            chars += length
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    fun pairs(glossary: String): List<Pair<String, String>> =
        glossary.lineSequence()
            .map { it.trim() }
            .filter { it.contains('=') }
            .map { line ->
                val parts = line.split('=', limit = 2)
                parts[0].trim() to parts[1].trim()
            }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
            .take(MAX_GLOSSARY_LINES)
            .toList()

    fun singlePrompt(
        source: String,
        targetLanguage: String,
        context: String?,
        glossary: String,
        sourceLanguage: String = "",
    ): String = prompt(listOf(source), targetLanguage, context, glossary, numbered = false, sourceLanguage = sourceLanguage)

    fun prompt(segments: List<String>, targetLanguage: String, context: String?, glossary: String): String =
        prompt(segments, targetLanguage, context, glossary, numbered = true)

    private fun prompt(
        segments: List<String>,
        targetLanguage: String,
        context: String?,
        glossary: String,
        numbered: Boolean,
        sourceLanguage: String = "",
    ): String {
        val lang = targetLanguage.trim().ifEmpty { "简体中文" }
        val origin = sourceLanguage.trim()
        val chinese = lang.any { it.code in 0x4E00..0x9FFF }
        val relevant = com.tools123.epubreader.core.GlossaryRules.select(
            com.tools123.epubreader.core.GlossaryRules.parse(glossary).pairs,
            emptyList(), segments.joinToString("\n"),
        )
        val terms = pairs(relevant.joinToString("\n"))
        val background = context?.trim()?.take(400).orEmpty()
        val body = if (numbered) {
            segments.mapIndexed { index, segment -> "${index + 1}. $segment" }.joinToString("\n")
        } else {
            segments.joinToString("\n")
        }
        return if (chinese) {
            buildString {
                if (terms.isNotEmpty()) {
                    append("参考下面的翻译：\n")
                    terms.forEach { (from, to) -> append(from).append(" 翻译成 ").append(to).append('\n') }
                    append('\n')
                }
                if (background.isNotEmpty()) {
                    append("背景信息：\n").append(background)
                    // A small model copies what it was just shown: without this line a page title ends up
                    // inside the 译文, which the reader then reads as part of the sentence.
                    append("\n（上面的背景只帮你判断词义：不要翻译它，也不要把它写进译文。）\n\n")
                }
                if (origin.isNotEmpty()) {
                    append("原文语言：").append(origin).append("\n\n")
                }
                append("将以下文本翻译为").append(lang)
                append("，注意**只需要输出翻译后的结果，不要额外解释**：\n\n")
                append(body)
            }
        } else {
            buildString {
                if (terms.isNotEmpty()) {
                    append("Reference the following translations:\n")
                    terms.forEach { (from, to) -> append(from).append(" translates to ").append(to).append('\n') }
                    append('\n')
                }
                if (background.isNotEmpty()) {
                    append("Background:\n").append(background)
                    append("\n(The background only says what the text means: do not translate it, and leave it out of the answer.)\n\n")
                }
                if (origin.isNotEmpty()) {
                    append("Source language: ").append(origin).append("\n\n")
                }
                append("Translate the following text into ").append(lang)
                append(". Note that you should **only output the translated result without any additional explanation**:\n\n")
                append(body)
            }
        }
    }

    fun parse(answer: String, count: Int): List<String>? {
        val lines = answer.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> NUMBERED.find(line)?.let { it.groupValues[1].toIntOrNull() to it.groupValues[2].trim() } }
            .toList()
        if (lines.size != count) return null
        if (lines.map { it.first } != (1..count).toList()) return null
        return lines.map { it.second.substringAfter("</think>").trim() }
    }

    fun maxTokens(segments: List<String>): Int {
        val source = segments.sumOf { it.length }
        return (64 + source * 2).coerceIn(256, 1500)
    }
}
