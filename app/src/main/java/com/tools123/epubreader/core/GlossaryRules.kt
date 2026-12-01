package com.tools123.epubreader.core

import java.util.Locale

/** Shared validation for the editor, imports and bounded translation prompts. */
object GlossaryRules {
    const val MAX_ENTRIES = 10000
    const val MAX_FILE_BYTES = 2 * 1024 * 1024
    const val MAX_TERM_CHARS = 128
    const val PROMPT_ENTRIES = 24
    const val PROMPT_CHARS = 1200
    data class Parsed(val pairs: List<TermPair>, val invalidLines: List<Int>, val duplicates: Int)
    fun key(source: String) = source.trim().lowercase(Locale.ROOT)
    fun valid(pair: TermPair): Boolean = listOf(pair.source, pair.target).all {
        it.isNotBlank() && it.length <= MAX_TERM_CHARS && it.none { c -> c.isISOControl() || c == '=' }
    }
    fun parse(text: String, extension: String = "txt"): Parsed {
        val pairs = linkedMapOf<String, TermPair>()
        val invalid = mutableListOf<Int>()
        var duplicates = 0
        text.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, raw ->
            val line = raw.trim()
            if (line.isBlank() || line.startsWith('#')) return@forEachIndexed
            val fields = when (extension.lowercase(Locale.ROOT)) {
                "csv" -> csvRow(line)
                "tsv" -> line.split('\t')
                else -> line.split('=', limit = 2)
            }
            if (fields?.size != 2) { invalid += index + 1; return@forEachIndexed }
            val pair = TermPair(fields[0].trim(), fields[1].trim())
            if (index == 0 && key(pair.source) in setOf("source", "原文", "原词") &&
                key(pair.target) in setOf("target", "译文", "译词")) return@forEachIndexed
            if (!valid(pair)) { invalid += index + 1; return@forEachIndexed }
            if (pairs.put(key(pair.source), pair) != null) duplicates++
        }
        return Parsed(pairs.values.toList(), invalid, duplicates)
    }
    private fun csvRow(line: String): List<String>? {
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"') {
                if (quoted && i + 1 < line.length && line[i + 1] == '"') { field.append('"'); i++ }
                else quoted = !quoted
            } else if (c == ',' && !quoted) { fields += field.toString(); field.clear() }
            else field.append(c)
            i++
        }
        if (quoted) return null
        fields += field.toString()
        return fields
    }
    fun encode(pairs: List<TermPair>): String = pairs.joinToString("\n") { "${it.source} = ${it.target}" }
    fun merge(existing: List<TermPair>, incoming: List<TermPair>): List<TermPair> {
        val map = linkedMapOf<String, TermPair>()
        (existing + incoming).forEach { map[key(it.source)] = it }
        return map.values.toList()
    }
    private fun matches(text: String, term: String): Boolean {
        var at = text.indexOf(term, ignoreCase = true)
        fun word(c: Char) = c.isLetterOrDigit() && c.code < 128 || c == '_'
        while (at >= 0) {
            val end = at + term.length
            if ((!word(term.first()) || at == 0 || !word(text[at - 1])) &&
                (!word(term.last()) || end == text.length || !word(text[end]))) return true
            at = text.indexOf(term, at + 1, ignoreCase = true)
        }
        return false
    }
    fun select(manual: List<TermPair>, learned: List<TermPair>, source: String, matchTarget: Boolean = false): List<String> {
        val unique = linkedMapOf<String, TermPair>()
        // Manual definitions win, even if an automatically learned translation differs.
        (manual + learned).forEach { if (valid(it)) unique.putIfAbsent(key(it.source), it) }
        val manualKeys = manual.mapTo(hashSetOf()) { key(it.source) }
        val matching = unique.values.filter { matches(source, it.source) || (matchTarget && matches(source, it.target)) }
            .sortedWith(compareBy<TermPair> { key(it.source) !in manualKeys }.thenByDescending { it.source.length })
        val result = mutableListOf<String>()
        var chars = 0
        for (pair in matching) {
            val line = "${pair.source} = ${pair.target}"
            if (result.size >= PROMPT_ENTRIES) break
            if (chars + line.length + 1 > PROMPT_CHARS) continue
            result += line
            chars += line.length + 1
        }
        return result
    }
}
