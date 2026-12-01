package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.BookFormat
import java.io.File
import java.util.Locale

data class WalkedFile(
    val file: File,
    val format: BookFormat,
    val modifiedMillis: Long,
)

object DeviceFileWalk {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")

    fun isImage(name: String) = extension(name) in IMAGE_EXTENSIONS

    fun files(root: File, formats: Set<BookFormat>, maxDepth: Int = 6, limit: Int = 4000): List<WalkedFile> {
        if (formats.isEmpty() || limit <= 0 || !root.isDirectory) return emptyList()
        val out = ArrayList<WalkedFile>(64)
        walk(root, depth = 0, maxDepth = maxDepth, limit = limit, out = out) { file ->
            val format = formatOf(file.name, formats) ?: return@walk null
            WalkedFile(file, format, file.lastModified())
        }
        return out
    }

    fun images(roots: List<File>, maxDepth: Int = 6, limit: Int = 4000): List<WalkedFile> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<WalkedFile>(64)
        for (root in roots) {
            if (out.size >= limit) break
            if (!root.isDirectory) continue
            walk(root, depth = 0, maxDepth = maxDepth, limit = limit, out = out) { file ->
                if (!isImage(file.name)) return@walk null
                WalkedFile(file, BookFormat.PDF, file.lastModified())
            }
        }
        return out
    }

    fun formatOf(name: String, formats: Set<BookFormat>): BookFormat? {
        val ext = extension(name)
        return formats.firstOrNull { it.storageExtension.equals(ext, ignoreCase = true) }
    }

    fun matches(query: String, name: String, folder: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return name.contains(needle, ignoreCase = true) || folder.contains(needle, ignoreCase = true)
    }

    fun formatBytes(size: Long): String {
        if (size < 1024) return "$size B"
        val kb = size / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.1f GB", mb / 1024.0)
    }

    private fun walk(
        dir: File,
        depth: Int,
        maxDepth: Int,
        limit: Int,
        out: MutableList<WalkedFile>,
        accept: (File) -> WalkedFile?,
    ) {
        if (depth > maxDepth || out.size >= limit) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (out.size >= limit) return
            if (child.name.startsWith('.')) continue
            if (child.isDirectory) {
                if (!descend(child)) continue
                walk(child, depth + 1, maxDepth, limit, out, accept)
            } else if (child.isFile && child.length() > 0L) {
                val hit = accept(child) ?: continue
                out.add(hit)
            }
        }
    }

    private fun descend(dir: File): Boolean {
        val name = dir.name
        if (name.equals("Android", ignoreCase = true)) return false
        if (name.equals("lost+found", ignoreCase = true)) return false
        return true
    }

    private fun extension(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.US).trim()
}
