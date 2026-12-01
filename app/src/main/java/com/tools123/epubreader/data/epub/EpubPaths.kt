package com.tools123.epubreader.data.epub

import com.tools123.epubreader.R
import com.tools123.epubreader.core.text
import java.io.UnsupportedEncodingException
import java.net.URLDecoder

internal object EpubPaths {

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    fun normalize(href: String): String = href.trim().replace('\\', '/')

    fun isFragment(href: String): Boolean = href.startsWith("#")

    fun isExternal(href: String): Boolean = SCHEME.containsMatchIn(href) && !isDrivePath(href)

    fun decodePath(path: String): String = path.split('/').joinToString("/") { decodeSegment(it) }

    fun normalizeRelative(path: String): String? {
        if (path.isEmpty() || path.startsWith("/") || isDrivePath(path)) return null
        val segments = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isEmpty()) return null else segments.removeLast()
                else -> segments.addLast(segment)
            }
        }
        return if (segments.isEmpty()) null else segments.joinToString("/")
    }

    fun parentDir(filePath: String): String {
        val normalized = normalize(filePath)
        val index = normalized.lastIndexOf('/')
        return if (index <= 0) "" else normalized.substring(0, index)
    }

    fun resolve(baseDir: String, href: String): String {
        val cleaned = normalize(href)
        if (cleaned.isEmpty()) return cleaned
        if (isFragment(cleaned)) return cleaned
        if (cleaned.startsWith("/") || isDrivePath(cleaned)) {
            throw EpubException(text(R.string.error_epub_bad_path, href))
        }
        if (isExternal(cleaned)) return cleaned
        val path = decodePath(cleaned.substringBefore('#'))
        val fragment = cleaned.substringAfter('#', "")
        val joined = if (baseDir.isEmpty()) path else "$baseDir/$path"
        val normalized = normalizeRelative(joined)
            ?: throw EpubException(text(R.string.error_epub_bad_path, href))
        return if (fragment.isEmpty()) normalized else "$normalized#$fragment"
    }

    private fun isDrivePath(path: String): Boolean = path.length > 1 && path[1] == ':'

    private fun decodeSegment(segment: String): String {
        if (!segment.contains('%')) return segment
        return try {
            URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
        } catch (e: IllegalArgumentException) {
            segment
        } catch (e: UnsupportedEncodingException) {
            segment
        }
    }
}
