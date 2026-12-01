package com.tools123.epubreader.data.library

object MediaIndex {

    fun skip(name: String, relativePath: String): Boolean {
        if (name.isBlank() || name.startsWith('.')) return true
        val parts = relativePath.split('/', '\\').filter { it.isNotEmpty() }
        if (parts.any { it.startsWith('.') }) return true
        val top = parts.firstOrNull()?.lowercase().orEmpty()
        if (top in SYSTEM_TOP || top == "android") return true
        return false
    }

    fun scanPriority(path: String): Int = when (path.trim('/').substringBefore('/').lowercase()) {
        "download", "downloads" -> 0
        "documents", "books" -> 2
        "pictures", "dcim", "movies", "podcasts", "audiobooks", "recordings" -> 3
        else -> 4
    }

    fun wantsDocument(name: String, mime: String?): Boolean {
        if (name.isBlank() || name.startsWith('.')) return false
        val extension = name.substringAfterLast('.', "").lowercase().trim()
        if (extension in DOCUMENT_EXTENSIONS) return true
        val type = mime?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return type in DOCUMENT_MIMES
    }

    fun documentTitle(displayName: String): String {
        val clean = displayName.trim()
        val base = clean.substringBeforeLast('.').trim()
        return base.ifBlank { clean }.ifBlank { "book" }
    }

    fun titlesToRepair(generic: List<Pair<String, Long>>, hits: List<Pair<String, Long>>): Map<String, String> {
        val bySize = hits.groupBy { it.second }
        val repaired = linkedMapOf<String, String>()
        for ((id, size) in generic) {
            val names = bySize[size].orEmpty().map { it.first }.distinct()
            if (names.size == 1 && names.first().isNotBlank()) repaired[id] = names.first()
        }
        return repaired
    }

    fun duplicateIds(rows: List<Triple<String, String, Long>>): List<String> =
        rows.groupBy { it.second to it.third }
            .flatMap { (_, group) ->
                if (group.size < 2 || group.first().third <= 0L) emptyList()
                else group.drop(1).map { it.first }
            }

    internal val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "epub", "mobi", "azw3", "kf8", "zip", "txt", "text", "md", "markdown", "mdown", "csv", "xlsx", "pptx", "html", "htm", "xhtml", "json",
    )

    internal val DOCUMENT_MIMES = setOf(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/epub+zip",
        "application/x-mobipocket-ebook",
        "application/vnd.amazon.ebook",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "text/csv",
        "text/plain",
        "text/markdown",
        "text/html",
        "application/xhtml+xml",
        "application/json",
    )

    private val SYSTEM_TOP = setOf(
        "system", "vendor", "proc", "sys", "data", "dev", "acct", "cache", "apex", "odm", "product",
    )
}
