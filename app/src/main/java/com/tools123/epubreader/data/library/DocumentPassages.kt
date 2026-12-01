package com.tools123.epubreader.data.library

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln

/** Locations refer to extracted source text, never guessed layout page numbers. */
data class DocumentSourceBlock(val text: String, val section: String = "", val page: Int? = null,
    val paragraph: Int = 0, val line: Int? = null, val table: Int? = null, val row: Int? = null, val columns: IntArray? = null, val cellStarts: IntArray? = null, val numericValues: DoubleArray? = null)

internal data class DocumentPassage(val id: Int, val text: String, val source: DocumentSourceBlock,
    val start: Int, val end: Int) {
    fun location(): String = listOfNotNull(
        source.page?.let { "Page $it" }, source.section.takeIf { it.isNotBlank() },
        source.table?.let { "Table $it, row ${source.row}" },
        if (source.paragraph > 0) "Paragraph ${source.paragraph}" else null,
        source.line?.let { "Line $it" }, "characters ${start + 1}–$end"
    ).joinToString(" · ")
}

internal data class PassageHits(val direct: List<Int>, val ids: List<Int>, val text: String, val excerpts: Map<Int, String> = emptyMap())

/** Sparse BM25 index; no embedding model, network call, or quadratic term scans. */
internal class DocumentPassages(blocks: List<DocumentSourceBlock>) {
    constructor(text: String) : this(text.lineSequence().mapIndexedNotNull { i, line ->
        line.takeIf(String::isNotBlank)?.let { DocumentSourceBlock(it, paragraph=i+1, line=i+1) }
    }.toList())
    init {
        require(blocks.sumOf { it.text.length.toLong() } <= 4_000_000L) { "Document text exceeds the 4 million character limit" }
        require(blocks.size <= 100_000) { "Document contains too many paragraphs" }
    }
    val entries: List<DocumentPassage> = buildList {
        for (block in blocks) {
            if (block.text.isBlank()) continue
            var start = 0
            while (start < block.text.length) {
                var end = minOf(start + 1400, block.text.length)
                if (end < block.text.length) {
                    val boundary = (end - 1 downTo start + 700).firstOrNull { block.text[it] in "。！？.!?；; \n" }
                    end = boundary?.plus(1) ?: if (block.text[end].isLowSurrogate()) end - 1 else end
                }
                add(DocumentPassage(size + 1, block.text.substring(start,end),block,start,end))
                start = end
            }
        }
    }
    val passages: List<String> get() = entries.map { it.text }
    private data class Posting(val index: Int, val count: Int)
    private val index = HashMap<String, MutableList<Posting>>()
    private val lengths = IntArray(entries.size)
    private val folded = entries.map { normalize(it.text) }
    private val average: Double
    init {
        entries.forEachIndexed { i, entry ->
            val counts = tokens(entry.text).groupingBy { it }.eachCount()
            lengths[i] = counts.values.sum().coerceAtLeast(1)
            counts.forEach { (term,count) -> index.getOrPut(term) { mutableListOf() }.add(Posting(i,count)) }
        }
        average = lengths.average().takeIf { it.isFinite() && it > 0 } ?: 1.0
    }
    fun entry(id: Int) = entries.getOrNull(id - 1)
    fun numbered(i: Int): String = entries[i].let { "[S${it.id}] ${it.location()}\n${it.text}" }
    fun read(ids: List<Int>, neighbours: Boolean = true, budget: Int = 10000): PassageHits {
        val direct = ids.distinct().filter { entry(it) != null }.take(6)
        val order = linkedSetOf<Int>().apply {
            addAll(direct)
            if (neighbours) direct.forEach { id ->
                val source=entry(id)?.source
                if(source?.table!=null) entries.firstOrNull { it.source.table==source.table && it.source.section==source.section && it.source.row==1 }?.let { add(it.id) }
                for (near in listOf(id - 1,id + 1)) {
                    val a=entry(id); val b=entry(near)
                    // Never silently cross a PDF page or a named section boundary.
                    if (a != null && b != null && a.source.page == b.source.page && a.source.section == b.source.section) add(near)
                }
            }
        }
        val selected = mutableListOf<Int>(); var used=0
        for (id in order) {
            val size=numbered(id-1).length+2
            if (used+size > budget) continue
            selected += id; used += size
        }
        selected.sort()
        return PassageHits(direct,selected,selected.joinToString("\n\n") { numbered(it-1) })
    }
    fun retrieve(query: String, offset: Int = 0): PassageHits {
        val queryTerms=tokens(query).distinct().take(80)
        val scores=DoubleArray(entries.size)
        for (term in queryTerms) {
            val postings=index[term] ?: continue
            val idf=ln(1.0+(entries.size-postings.size+0.5)/(postings.size+0.5))
            for ((i,tf) in postings) scores[i] += idf * tf * 2.2 / (tf + 1.2*(0.25+0.75*lengths[i]/average))
        }
        val phrase=normalize(query).trim()
        if (phrase.length in 3..160) {
            val exact=Regex("(?<![\\p{L}\\p{N}_])"+Regex.escape(phrase)+"(?![\\p{L}\\p{N}_])")
            val han=phrase.any { it.code in 0x3400..0x9fff }
            folded.forEachIndexed { i,t -> if (if(han) phrase in t else exact.containsMatchIn(t)) scores[i] += 3.0 }
        }
        val ranked=scores.indices.filter { scores[it] > 0 }.sortedWith(compareByDescending<Int> { scores[it] }.thenBy { it })
            .drop(offset.coerceIn(0,100)).take(4).map { it+1 }
        // A short one-passage attachment can still be answered without a lexical hit.
        return read(if (ranked.isEmpty() && entries.size==1) listOf(1) else ranked)
    }
    fun search(query: String): String = retrieve(query).text.ifBlank { "No matching source passages. Try different keywords; do not invent evidence." }

    companion object {
        private val words=Regex("[\\p{IsHan}]+|[\\p{L}\\p{N}_]+")
        private val stopWords=setOf("what","the","is","a","of","it","and","in","this","document","please","are","to","does","how","for","an","as","at","on","with","was","were","be")
        private fun normalize(text: String)=Normalizer.normalize(text,Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        private fun tokens(text: String): List<String> = buildList {
            for (m in words.findAll(normalize(text))) {
                val w=m.value
                if (w.first().code in 0x3400..0x9fff) {
                    if(w.length==1) add(w) else w.windowed(2).forEach(::add)
                } else if(w !in stopWords) {
                    add(w)
                    if(w.length>4 && w.endsWith("s") && !w.endsWith("ss")) add(w.dropLast(1))
                }
            }
        }
        fun wantsOverview(question: String): Boolean {
            val q=question.trim()
            if (Regex("""(?:第.{1,8}[章节段页]|这[一段节章]|\b(?:section|chapter|paragraph)\s+\w+)""",RegexOption.IGNORE_CASE).containsMatchIn(q)) return false
            return q.isEmpty() || Regex("""(?:总结|概括|概述|摘要|梳理|主要内容|讲了什么|大意|summary|summari[sz]e|overview|tl;?dr)""",RegexOption.IGNORE_CASE).containsMatchIn(q)
        }
    }
}

internal fun packPassages(parts: List<String>, budget: Int = 9000): List<String> = buildList {
    val buf=StringBuilder()
    for(part in parts) {
        if(buf.isNotEmpty() && buf.length+part.length+2>budget) { add(buf.toString());buf.clear() }
        if(buf.isNotEmpty()) buf.append("\n\n")
        buf.append(part)
    }
    if(buf.isNotEmpty()) add(buf.toString())
}
