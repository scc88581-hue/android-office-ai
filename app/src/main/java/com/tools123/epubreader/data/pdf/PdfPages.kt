package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object PdfPages {

    const val DIRECTORY = "pages"

    const val PAGE_DIMENSION = 1600

    private val PAGE_NAME = Regex("^page-(\\d{4,6})\\.jpg$")

    fun fileName(page: Int): String = String.format(Locale.US, "page-%04d.jpg", page)

    fun source(page: Int): String = "../$DIRECTORY/${fileName(page)}"

    fun pageOf(relativePath: String): Int? {
        if (!relativePath.startsWith("$DIRECTORY/")) return null
        val name = relativePath.substringAfterLast('/')
        return PAGE_NAME.find(name)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun normalizePath(src: String): String? {
        val stack = mutableListOf<String>()
        for (part in src.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack += part
            }
        }
        return stack.joinToString("/").takeIf { it.isNotBlank() && !it.contains(":") }
    }

    fun parse(spec: String, pageCount: Int): List<Int> {
        if (pageCount <= 0) return emptyList()
        val found = mutableListOf<Int>()
        val seen = HashSet<Int>()
        for (part in spec.split(',', '，', ' ', ';', '；')) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val bounds = token.split('-', '–', '—', '~')
            val start = bounds.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
            val end = if (bounds.size == 1) start else bounds.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
            val from = min(start, end)
            val to = max(start, end)
            for (page in maxOf(1, from)..minOf(pageCount, to)) {
                if (page in 1..pageCount && seen.add(page)) found += page
            }
        }
        return found
    }
}

class PdfPageSource(
    private val booksRoot: File,
    private val renderer: PdfPageRenderer = PdfPageRenderer(),
    private val maxCachedBytes: Long = MAX_CACHE_BYTES,
    private val sourcePdf: (String) -> File? = { null },
) {

    private val lock = Any()

    private val cache = LinkedHashMap<String, ByteArray>(32, 0.75f, true)
    private var cachedBytes = 0L

    fun pageImage(bookId: String, page: Int, maxDimension: Int): ByteArray? {
        if (page < 1 || bookId.isBlank() || bookId.contains("..") || bookId.contains('/')) return null
        val key = "$bookId@$page@$maxDimension"
        synchronized(lock) { cache[key]?.let { return it } }
        val pdf = sourcePdf(bookId) ?: File(File(booksRoot, bookId), BookFormats.sourceName(BookFormat.PDF))
        val bytes = renderer.render(pdf, page, maxDimension) ?: return null
        synchronized(lock) {
            cache[key] = bytes
            cachedBytes += bytes.size.toLong()
            trimCache()
        }
        return bytes
    }

    fun warm(bookId: String, pages: List<Int>, maxDimension: Int) {
        pages.forEach { page -> pageImage(bookId, page, maxDimension) }
    }

    fun forget(bookId: String) {
        if (bookId.isBlank()) return
        val prefix = "$bookId@"
        synchronized(lock) {
            val stale = cache.keys.filter { it.startsWith(prefix) }
            stale.forEach { id -> cache.remove(id)?.let { cachedBytes -= it.size.toLong() } }
        }
    }

    internal fun cachedPageCount(): Int = synchronized(lock) { cache.size }

    private fun trimCache() {
        while (cache.isNotEmpty() && (cache.size > MAX_ENTRIES || cachedBytes > maxCachedBytes)) {
            val oldest = cache.entries.iterator()
            if (!oldest.hasNext()) break
            val entry = oldest.next()
            cachedBytes -= entry.value.size.toLong()
            oldest.remove()
        }
    }

    companion object {
        private const val MAX_ENTRIES = 24
        private const val MAX_CACHE_BYTES = 12L * 1024 * 1024
    }
}
