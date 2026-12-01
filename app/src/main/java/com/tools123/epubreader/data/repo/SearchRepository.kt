package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.ChapterDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.tools123.epubreader.R
import java.text.Normalizer

data class SearchCursor(val href: String, val chunkStart: Int, val nextIndex: Int)
data class SearchHit(val chapterHref: String, val chapterTitle: String, val snippet: String, val ratio: Float = 0f, val cursor: SearchCursor? = null, val sourceOffset: Int = 0, val matchedText: String = "", val pageY: Float? = null)

internal fun normalizeSearchText(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
    .replace("\u00ad", "")
    .replace(Regex("(?<=\\p{L})-\\r?\\n(?=\\p{L})"), "")
    .replace(Regex("(?<=[\\p{IsHan}])\\s+(?=[\\p{IsHan}])"), "")
    .replace(Regex("[\\s\\u00a0]+"), " ")

/** Linear-time literal matching avoids pathological repeated-prefix searches. */
internal fun searchMatches(text: String, needle: String, start: Int = 0, checkCancelled: () -> Unit = {}): Sequence<Int> = sequence {
    if (needle.isEmpty()) return@sequence
    val pattern = needle.map { it.uppercaseChar().lowercaseChar() }
    val prefix = IntArray(pattern.size)
    var matched = 0
    for (i in 1 until pattern.size) {
        while (matched > 0 && pattern[i] != pattern[matched]) matched = prefix[matched - 1]
        if (pattern[i] == pattern[matched]) matched++
        prefix[i] = matched
    }
    matched = 0
    for (i in start until text.length) {
        if (i % 4096 == 0) checkCancelled()
        val character = text[i].uppercaseChar().lowercaseChar()
        while (matched > 0 && character != pattern[matched]) matched = prefix[matched - 1]
        if (character == pattern[matched]) matched++
        if (matched == pattern.size) { yield(i - pattern.size + 1); matched = 0 }
    }
}

private class SearchText(val value: String, val offsets: IntArray)

// Offsets use Unicode code points, matching SQLite length() and substr().
private fun mappedText(raw: String): SearchText {
    val folded = StringBuilder()
    val positions = ArrayList<Int>(raw.length)
    val groups = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
    groups.setText(raw)
    var start = groups.first()
    var source = 0
    while (start < raw.length) {
        val end = groups.next()
        val piece = if (end == start + 1 && raw[start].code < 128) raw[start].toString()
            else Normalizer.normalize(raw.substring(start, end), Normalizer.Form.NFKC)
        for (c in piece) if (c != '\u00ad') { folded.append(c); positions.add(source) }
        source += raw.codePointCount(start, end)
        start = end
    }
    val output = StringBuilder()
    val offsets = ArrayList<Int>(folded.length + 1)
    var at = 0
    for (match in searchSeparators.findAll(folded)) {
        while (at < match.range.first) { output.append(folded[at]); offsets.add(positions[at++]) }
        if (match.groups[1] != null) { output.append(' '); offsets.add(positions[at]) }
        at = match.range.last + 1
    }
    while (at < folded.length) { output.append(folded[at]); offsets.add(positions[at++]) }
    offsets.add(source)
    return SearchText(output.toString(), offsets.toIntArray())
}
private val searchSeparators = Regex("""(?<=\p{L})-\r?\n(?=\p{L})|(?<=[\p{IsHan}])\s+(?=[\p{IsHan}])|([\s\u00a0]+)""")

class SearchRepository(private val chapterDao: ChapterDao, private val pdf: PdfSearchSource? = null,
    private val ui: com.tools123.epubreader.core.UiText? = null) {
    suspend fun search(bookId: String, query: String, limit: Int = Int.MAX_VALUE, offset: Int = 0,
        after: SearchCursor? = null, onProgress: (String) -> Unit = {}): List<SearchHit> = withContext(Dispatchers.IO) {
        val needle = normalizeSearchText(query.trim())
        if (needle.isEmpty() || limit <= 0) return@withContext emptyList()
        val context = currentCoroutineContext()
        val hits = mutableListOf<SearchHit>()
        var skipped = 0
        // Return the first unconsumed normalized index, or null when the result page is full.
        fun collect(href: String, title: String, raw: String, text: SearchText, base: Int, total: Int, valid: Int, start: Int = 0, y: ((Int) -> Float)? = null): Int? {
            val from = after?.takeIf { it.href == href && it.chunkStart == base }?.nextIndex ?: start
            var next = maxOf(valid, from)
            for (index in searchMatches(text.value, needle, from) { context.ensureActive() }) {
                if (index >= valid) break
                next = maxOf(next, index + needle.length)
                if (skipped++ < offset) continue
                val first = (index - 45).coerceAtLeast(0)
                val end = (index + needle.length + 65).coerceAtMost(text.value.length)
                val source = base + text.offsets[index]
                val rawStart = raw.offsetByCodePoints(0, text.offsets[index])
                val rawEnd = raw.offsetByCodePoints(rawStart, (text.offsets[index + needle.length] - text.offsets[index]).coerceIn(0, 200))
                val matched = raw.substring(rawStart, rawEnd)
                hits += SearchHit(href, title, (if (first > 0) "…" else "") + text.value.substring(first, end) +
                    (if (end < text.value.length) "…" else ""), source.toFloat() / total.coerceAtLeast(1),
                    SearchCursor(href, base, index + needle.length), source, matched, y?.invoke(source))
                if (hits.size == limit) return null
            }
            return next
        }
        val pageStart = after?.href?.removePrefix("@page:")?.toIntOrNull() ?: 0
        val handled = pdf?.pages(bookId, onProgress, pageStart) { page, raw, y ->
            val text = mappedText(raw)
            collect("@page:$page", ui?.get(R.string.search_page_number, page + 1).orEmpty(), raw, text, 0,
                raw.codePointCount(0, raw.length), text.value.length, y = y) != null
        } ?: false
        if (!handled) {
            val chapters = chapterDao.searchChapters(bookId)
            val firstChapter = chapters.indexOfFirst { it.href == after?.href }.coerceAtLeast(0)
            for (i in firstChapter until chapters.size) {
                val chapter = chapters[i]
                ui?.let { onProgress(it.get(R.string.search_chapter_progress, i + 1, chapters.size)) }
                var base = after?.takeIf { it.href == chapter.href }?.chunkStart ?: 0
                var normalizedStart = 0
                var readSize = maxOf(16384, needle.length + 512)
                while (base < chapter.textLength) {
                    context.ensureActive()
                    val raw = chapterDao.searchChunk(bookId, chapter.href, base + 1, readSize).orEmpty()
                    if (raw.isEmpty()) break
                    val count = raw.codePointCount(0, raw.length)
                    val text = mappedText(raw)
                    val last = base + count >= chapter.textLength
                    val valid = if (last) text.value.length else (text.value.length - needle.length - 256).coerceAtLeast(0)
                    val advance = if (last) count else text.offsets[valid]
                    if (!last && advance == 0) { readSize = (readSize.toLong() * 2).coerceAtMost(chapter.textLength.toLong()).toInt(); continue }
                    val next = collect(chapter.href, chapter.title, raw, text, base, chapter.textLength, valid, normalizedStart)
                        ?: return@withContext hits
                    if (last) break
                    base += text.offsets[next]
                    // A source character can expand into several normalized units (e.g. ﬁ → fi).
                    var firstUnit = next
                    while (firstUnit > 0 && text.offsets[firstUnit - 1] == text.offsets[next]) firstUnit--
                    normalizedStart = next - firstUnit
                }
            }
            ui?.let { onProgress(it.get(R.string.search_match_count, hits.size + offset)) }
        }
        hits
    }
}

internal fun searchLikePattern(needle: String): String = buildString {
    append('%')
    for (character in needle) {
        if (character == '\\' || character == '%' || character == '_') append('\\')
        append(character)
    }
    append('%')
}
