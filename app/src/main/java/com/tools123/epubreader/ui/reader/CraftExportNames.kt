package com.tools123.epubreader.ui.reader

internal class ExportNamesExhausted : Exception()

internal fun craftExportNames(name: String, stemSuffix: String = ""): Sequence<String> {
    val cleaned = name.map { if (it.code < 32 || it in "/\\:*?\"<>|") '_' else it }.joinToString("")
    val stem = cleaned.substringBeforeLast('.').ifBlank { "export" }
    val extension = cleaned.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    return (0..100).asSequence().map { n ->
        val suffix = stemSuffix + if (n == 0) extension else ".$n$extension"
        // Android external storage limits a filename component to 255 UTF-8 bytes.
        var end = stem.length
        while ((stem.substring(0, end) + suffix).toByteArray().size > 255 && end > 0) {
            end = stem.offsetByCodePoints(end, -1)
        }
        stem.substring(0, end) + suffix
    }
}
