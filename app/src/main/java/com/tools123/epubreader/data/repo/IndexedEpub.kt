package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.epub.ContainerParser
import com.tools123.epubreader.data.epub.OpfParser
import java.io.File
import java.util.zip.ZipFile

/** Retain navigation metadata. Chapters, fonts and illustrations come from the source EPUB. */
internal object IndexedEpub {
    private const val SOURCE = ".epub-path"
    private const val CACHE = ".resource-cache"

    fun compact(root: File, source: File, cache: File) {
        val opfPath = ContainerParser.findOpfPath(root)
        val opf = OpfParser.parse(root, opfPath)
        val keep = listOfNotNull("META-INF/container.xml", opf.opfPath, opf.navPath, opf.ncxPath)
            .mapTo(HashSet()) { File(root, it).canonicalFile }
        File(root.parentFile, SOURCE).writeText(source.path)
        File(root.parentFile, CACHE).writeText(cache.path)
        root.walkBottomUp().forEach {
            if (it.isFile && it.canonicalFile !in keep) it.delete()
            else if (it != root && it.isDirectory) it.delete()
        }
    }

    @Synchronized fun resource(root: File, relative: String): File? {
        val base = root.canonicalFile
        val local = File(base, relative).canonicalFile
        if (local == base || !local.toPath().startsWith(base.toPath())) return null
        if (local.isFile) return local
        val directory = base.parentFile
        val marker = File(directory, SOURCE)
        if (!marker.isFile) return null
        val source = File(marker.readText())
        if (!source.isFile) return null
        val cache = File(File(directory, CACHE).readText())
        val path = local.relativeTo(base).invariantSeparatorsPath
        val version = File(cache, "${source.length()}-${source.lastModified()}")
        val target = File(version, path)
        if (target.isFile) return target
        return ZipFile(source).use { zip ->
            val entry = zip.getEntry(path) ?: return@use null
            if (entry.isDirectory || entry.size !in 0..400L * 1024 * 1024) return@use null
            target.parentFile!!.mkdirs()
            val tmp = File.createTempFile("part-", ".tmp", target.parentFile)
            try {
                zip.getInputStream(entry).use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(32768)
                        var count = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            check(count <= entry.size)
                            output.write(buffer, 0, n)
                        }
                        check(count == entry.size)
                    }
                }
                check(tmp.renameTo(target))
                target
            } finally { tmp.delete() }
        }
    }

    fun relocate(directory: File, source: File) {
        File(directory, SOURCE).takeIf { it.isFile }?.writeText(source.path)
    }
}
