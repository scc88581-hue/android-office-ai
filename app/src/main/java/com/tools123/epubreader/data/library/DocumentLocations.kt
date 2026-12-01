package com.tools123.epubreader.data.library

/** Offsets refer to the rendered row, so a value containing delimiters cannot forge a cell. */
internal fun spreadsheetRow(sheet: String, row: Int, cells: List<com.tools123.epubreader.data.document.SheetCell>): DocumentSourceBlock {
    val columns = IntArray(cells.size)
    val starts = IntArray(cells.size)
    val numbers = DoubleArray(cells.size) { Double.NaN }
    val text = buildString {
        cells.forEachIndexed { index, (column, value, number) ->
            if (number != null) numbers[index] = number
            if (index > 0) append(" | ")
            columns[index] = column
            starts[index] = length
            var n = column + 1
            val letters = StringBuilder()
            while (n > 0) {
                letters.append('A' + (n - 1) % 26)
                n = (n - 1) / 26
            }
            append(letters.reverse()).append(row).append(": ").append(value)
        }
    }
    return DocumentSourceBlock(text, section = sheet, line = row, columns = columns, cellStarts = starts, numericValues = numbers)
}

private val address = Regex("""[$]?([A-Za-z]{1,3})[$]?([1-9][0-9]{0,6})""")
private fun cellAddress(value: String): Pair<Int, Int>? {
    val match = address.matchEntire(value.trim()) ?: return null
    val column = match.groupValues[1].uppercase(java.util.Locale.ROOT).fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) }
    val row = match.groupValues[2].toInt()
    return if (column <= 16384 && row <= 1048576) column - 1 to row else null
}

internal fun DocumentPassages.sheetRange(sheet: String, range: String, after: Int): PassageHits {
    val ends = range.split(':', limit = 2)
    val first = cellAddress(ends.first())
    val last = cellAddress(ends.last())
    if (first == null || last == null || last.first < first.first || last.second < first.second)
        return PassageHits(emptyList(), emptyList(), "Use an A1 cell or rectangular A1:B12 range.")
    val excerpts = linkedMapOf<Int, String>()
    var remaining = 8500
    var more = false
    for (p in entries.asSequence().drop(after.coerceIn(0, entries.size))) {
        val source = p.source
        val columns = source.columns ?: continue
        if (!sheet.equals(source.section, true) || source.line !in first.second..last.second) continue
        val starts = requireNotNull(source.cellStarts)
        val selected = buildList {
            // A wide row may span many passages. Start at the cell containing this passage.
            val found = starts.binarySearch(p.start)
            var i = if (found >= 0) found else (-found - 2).coerceAtLeast(0)
            while (i < starts.size && starts[i] < p.end) {
                if (columns[i] in first.first..last.first) {
                    val from = maxOf(starts[i], p.start)
                    val until = minOf(p.end, if (i == columns.lastIndex) source.text.length else starts[i+1] - 3)
                    if (from < until) add(source.text.substring(from, until))
                }
                i++
            }
        }
        if (selected.isEmpty()) continue
        val text = "[S${p.id}] ${p.location().take(240)}\n" + selected.joinToString(" | ")
        if (text.length > remaining || excerpts.size >= 32) { more = true; break }
        excerpts[p.id] = text
        remaining -= text.length + 2
    }
    val hint = if (more) "\nMore matches. Continue with after=${excerpts.keys.last()}." else ""
    return PassageHits(excerpts.keys.toList(), excerpts.keys.toList(),
        excerpts.values.joinToString("\n\n").ifBlank { "No populated cells in this sheet and range after the requested cursor." } + hint, excerpts)
}

internal fun DocumentPassages.structure(after: Int): PassageHits {
    val sections = entries.asSequence().distinctBy { Triple(it.source.page, it.source.section, it.source.table) }
        .filter { it.id > after }.take(25).toList()
    val page = sections.take(24)
    val excerpts = page.associate { it.id to "[S${it.id}] ${it.location().take(240)}" }
    val hint = if (sections.size > page.size) "\nContinue with after=${page.last().id}." else ""
    return PassageHits(excerpts.keys.toList(), excerpts.keys.toList(), excerpts.values.joinToString("\n") + hint, excerpts)
}

/** Compare saved numeric values in one column. Text, errors and unevaluated formulas are skipped. */
internal fun DocumentPassages.columnExtremes(sheet: String, range: String): PassageHits {
    val parts = range.trim().split(':', limit = 2)
    fun bound(raw: String, last: Boolean): Pair<Int, Int>? {
        val bare = raw.removePrefix("$")
        return cellAddress(if (bare.all { it.isLetter() }) bare + (if (last) "1048576" else "1") else raw)
    }
    val first = bound(parts.first(), false)
    val last = bound(parts.last(), true)
    if (first == null || last == null || first.first != last.first || first.second > last.second)
        return PassageHits(emptyList(), emptyList(), "Choose one numeric column, for example B:B or B2:B100.")
    data class Value(val id: Int, val address: String, val value: Double)
    var low: Value? = null
    var high: Value? = null
    var count = 0
    for (p in entries) {
        val source = p.source
        if (!source.section.equals(sheet,true) || source.line !in first.second..last.second) continue
        val columns = source.columns ?: continue
        val starts = requireNotNull(source.cellStarts)
        val values = requireNotNull(source.numericValues)
        val start = starts.binarySearch(p.start).let { if (it >= 0) it else -it-1 }
        for (i in start until starts.size) {
            if (starts[i] >= p.end) break
            if (columns[i] != first.first || !values[i].isFinite()) continue
            count++
            val item = Value(p.id,source.text.substring(starts[i],source.text.indexOf(':',starts[i])),values[i])
            if (low == null || item.value < low.value) low = item
            if (high == null || item.value > high.value) high = item
        }
    }
    if (low == null || high == null) return PassageHits(emptyList(),emptyList(),"No saved numeric values in this range.")
    val lines = listOf("Minimum" to low, "Maximum" to high).groupBy { it.second.id }.mapValues { (_, items) ->
        items.joinToString("\n") { (label, item) -> "[S${item.id}] $label: $sheet!${item.address} = ${item.value} ($count numeric cells in $range; first occurrence on ties)." }
    }
    return PassageHits(lines.keys.toList(),lines.keys.toList(),lines.values.joinToString("\n"),lines)
}
