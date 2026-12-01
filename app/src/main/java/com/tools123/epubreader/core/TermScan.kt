package com.tools123.epubreader.core

data class TermPair(val source: String, val target: String)

object TermScan {

    const val MAX_SOURCE_CHARS = 48
    const val MAX_TARGET_CHARS = 48

    private val LATIN_NAME = Regex("\\b[A-Z][a-z]{1,19}(?:[ \\-][A-Z][a-z]{1,19}){0,2}\\b")
    private val LATIN_CAPS = Regex("\\b[A-Z]{2,12}[a-z0-9]*\\b")
    private val HAN_RUN = Regex("[\\p{IsHan}]{2,8}")
    private val KANA_RUN = Regex("[\\p{IsHiragana}\\p{IsKatakana}]{2,8}")

    private val STOP_LATIN = setOf(
        "the", "this", "that", "these", "those", "and", "but", "or", "if", "then", "there", "here",
        "they", "their", "them", "he", "she", "it", "its", "his", "her", "him", "we", "you", "your",
        "in", "on", "at", "of", "to", "for", "with", "from", "by", "as", "is", "are", "was", "were",
        "be", "been", "being", "have", "has", "had", "do", "does", "did", "will", "would", "can",
        "could", "should", "must", "may", "might", "when", "where", "what", "which", "who", "whom",
        "why", "how", "all", "any", "some", "not", "one", "two", "three", "chapter", "book", "part",
        "page", "volume", "prologue", "epilogue", "preface", "author", "mr", "mrs", "ms", "dr", "sir",
        "good", "new", "old", "first", "last", "next", "back", "after", "before", "again", "once",
        "something", "nothing", "everything", "someone", "no one", "say", "said", "says", "told",
        "asked", "answered", "looked", "felt", "knew", "thought", "wanted", "needed", "began",
    )

    private val STOP_HAN = setOf(
        "一个", "什么", "我们", "他们", "你们", "她们", "它们", "自己", "知道", "这样", "那样", "这个",
        "那个", "时候", "现在", "已经", "因为", "所以", "但是", "可是", "如果", "虽然", "一样", "不是",
        "没有", "可以", "需要", "一切", "有些", "很多", "这里", "那里", "起来", "出来", "过去", "不过",
        "而且", "还是", "或者", "十分", "非常", "一直", "于是", "然后", "只是", "应该", "必须", "地方",
        "东西", "事情", "问题", "时候", "开始", "下来", "上去", "不能", "不会", "不要", "为什么", "怎么",
        "多少", "几个", "有些", "任何", "每个", "这位", "那位", "一种", "一些", "如此", "于是",
    )

    fun candidates(text: String, limit: Int = 80, minRuns: Int = 2): List<String> {
        val runs = LinkedHashMap<String, Int>()
        visitCandidates(text) { word, _ -> runs[word] = (runs[word] ?: 0) + 1 }
        val kept = runs.filterValues { it >= minRuns }.keys.sortedBy { run ->
            -(runs[run] ?: 0)
        }
        val longestFirst = kept.sortedByDescending { it.length }
        val accepted = mutableListOf<String>()
        for (word in longestFirst) {
            if (accepted.none { it.contains(word) && it != word }) accepted += word
        }
        return accepted.take(limit)
    }

    @kotlinx.serialization.Serializable
    data class BookCandidate(val source: String, val example: String, var count: Int = 1)

    fun bookCandidates(paragraphs: Sequence<String>): List<BookCandidate> {
        val seen = linkedMapOf<String, BookCandidate>()
        for (paragraph in paragraphs) visitCandidates(paragraph) { word, offset ->
            val key = GlossaryRules.key(word)
            val existing = seen[key]
            if (existing != null) existing.count++ else {
                val example = paragraph.substring((offset - 60).coerceAtLeast(0),
                    (offset + word.length + 80).coerceAtMost(paragraph.length))
                seen[key] = BookCandidate(word, example)
            }
        }
        return seen.values.filter { it.count >= 2 || ' ' in it.source || LATIN_CAPS.matches(it.source) }
            .sortedByDescending { it.count }
    }

    private fun visitCandidates(text: String, visit: (String, Int) -> Unit) {
        fun add(word: String, offset: Int) {
            if (word.length in 2..MAX_SOURCE_CHARS && !isStopWord(word)) visit(word, offset)
        }
        LATIN_NAME.findAll(text).forEach { add(it.value, it.range.first) }
        LATIN_CAPS.findAll(text).forEach { add(it.value, it.range.first) }
        (HAN_RUN.findAll(text) + KANA_RUN.findAll(text)).forEach { match ->
            windows(match.value).forEach { add(it, match.range.first) }
        }
    }

    private fun windows(run: String): List<String> {
        if (run.length <= 4) return listOf(run)
        return (2..4).flatMap { size -> run.windowed(size) }
    }

    private fun isStopWord(word: String): Boolean {
        val parts = word.split(Regex("[ \\-]")).filter { it.isNotBlank() }
        if (parts.isEmpty()) return true
        if (parts.all { it.lowercase() in STOP_LATIN }) return true
        return word in STOP_HAN
    }

    fun parsePairs(answer: String): List<TermPair> {
        val pairs = mutableListOf<TermPair>()
        val seen = mutableSetOf<String>()
        answer.lineSequence()
            .flatMap { it.split(';', '|', '\u3000').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val cut = line.indexOf('=')
                if (cut <= 0) return@forEach
                val pair = TermPair(
                    source = cleanTerm(line.substring(0, cut)),
                    target = cleanTerm(line.substring(cut + 1)),
                )
                val key = pair.source.lowercase()
                if (isUseful(pair) && seen.add(key)) pairs += pair
            }
        return pairs
    }

    private fun cleanTerm(value: String): String =
        value.trim()
            .removePrefix("-")
            .trim()
            .trim('"', '\u201C', '\u201D', '\u300C', '\u300D', '\'', '`', '*', '\u3010', '\u3011', '[', ']')
            .replace(Regex("\\s+"), " ")
            .trim()

    fun isUseful(pair: TermPair): Boolean {
        val source = pair.source
        val target = pair.target
        if (source.isBlank() || target.isBlank()) return false
        if (source.length > MAX_SOURCE_CHARS || target.length > MAX_TARGET_CHARS) return false
        if (source.equals(target, ignoreCase = true)) return false
        if (source.lineSequence().count() > 1 || target.lineSequence().count() > 1) return false
        val sentenceEnd = charArrayOf('.', '!', '?', '\u3002', '\uFF01', '\uFF1F')
        if (source.any { it in sentenceEnd } || target.any { it in sentenceEnd }) return false
        if (isStopWord(source)) return false
        return ScriptCount.of(source).letters > 0
    }
}
