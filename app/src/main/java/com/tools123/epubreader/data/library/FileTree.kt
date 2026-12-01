package com.tools123.epubreader.data.library

import java.io.File
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes

data class FileTreeEntry(
    val path: String,
    val name: String,
    val directory: Boolean,
    val bytes: Long,
    val modified: Long,
)

/** Only list immediate children. Expanding a directory must never scan the whole device. */
object FileTree {
    fun children(directory: File): List<FileTreeEntry> {
        require(directory.isDirectory) { "文件夹已移动或不存在" }
        val started = System.nanoTime()
        return Files.newDirectoryStream(directory.toPath()).use { stream ->
            buildList {
                for (path in stream) {
                    check(System.nanoTime() - started < 3_000_000_000L) { "读取目录超时，请重试" }
                    val child = path.toFile()
                    if (!child.isHidden && !child.name.startsWith(".")) {
                        add(FileTreeEntry(child.absolutePath, child.name, child.isDirectory, if (child.isFile) child.length() else 0, child.lastModified()))
                    }
                }
            }
        }
    }

    data class SearchResult(val entries: List<FileTreeEntry>, val limited: Boolean, val unreadable: Int, val stopped: Boolean = false)

    /** Cancellable filename search; never follows a directory outside its selected root. */
    fun search(roots: List<File>, query: String, maxVisited: Int = 20_000, maxResults: Int = 1_000,
               shouldStop: () -> Boolean = { false },
               onProgress: (List<FileTreeEntry>) -> Unit = {},
               checkCancelled: () -> Unit = {}): SearchResult {
        val result = mutableListOf<FileTreeEntry>()
        val seen = mutableSetOf<String>()
        val started = System.nanoTime()
        var lastProgress = started
        var visited = 0
        var unreadable = 0
        var limited = false
        var stopped = false
        val needle = query.trim()
        for (root in roots) {
            // walkFileTree streams directory entries and does not follow symbolic links by default.
            val base = root.canonicalFile.toPath()
            Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
                private fun visit(path: Path, attrs: BasicFileAttributes?): FileVisitResult {
                    checkCancelled()
                    stopped = shouldStop()
                    val now = System.nanoTime()
                    limited = ++visited > maxVisited || result.size >= maxResults || now - started >= 5_000_000_000L
                    if (stopped || limited) return FileVisitResult.TERMINATE
                    if (attrs == null) { unreadable++; return FileVisitResult.CONTINUE }
                    val file = path.toFile()
                    if (attrs.isSymbolicLink || file.isHidden || file.name.startsWith(".")) return FileVisitResult.SKIP_SUBTREE
                    if (attrs.isDirectory && !seen.add(file.canonicalPath)) return FileVisitResult.SKIP_SUBTREE
                    if (path != base && file.name.contains(needle, ignoreCase = true)) {
                        result += FileTreeEntry(file.absolutePath, file.name, attrs.isDirectory, if (attrs.isRegularFile) attrs.size() else 0, attrs.lastModifiedTime().toMillis())
                    }
                    if (now - lastProgress >= 200_000_000L) { onProgress(result.toList()); lastProgress = now }
                    return FileVisitResult.CONTINUE
                }
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) = visit(dir, attrs)
                override fun visitFile(file: Path, attrs: BasicFileAttributes) = visit(file, attrs)
                override fun visitFileFailed(file: Path, exc: java.io.IOException) = visit(file, null)
            })
            if (limited || stopped) break
        }
        return SearchResult(result, limited, unreadable, stopped)
    }

    fun flatten(roots: List<FileTreeEntry>, expanded: Set<String>, children: Map<String, List<FileTreeEntry>>): List<Pair<FileTreeEntry, Int>> {
        val result = mutableListOf<Pair<FileTreeEntry, Int>>()
        val pending = java.util.ArrayDeque<Pair<FileTreeEntry, Int>>()
        roots.asReversed().forEach { pending.addLast(it to 0) }
        val seen = mutableSetOf<String>()
        while (pending.isNotEmpty()) {
            val (entry, depth) = pending.removeLast()
            if (!seen.add(entry.path)) continue
            result += entry to depth
            if (entry.path in expanded) children[entry.path].orEmpty().asReversed().forEach { pending.addLast(it to depth + 1) }
        }
        return result
    }
}
