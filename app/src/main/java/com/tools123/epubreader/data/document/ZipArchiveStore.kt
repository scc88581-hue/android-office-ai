package com.tools123.epubreader.data.document

import java.io.File
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

data class ZipBrowseRequest(val root: String, val archiveName: String, val sourcePath: String?, val token: String = java.util.UUID.randomUUID().toString(), val folder: String = root)

/** Disposable extraction only; imported books and the original archive are never removed here. */
class ZipArchiveStore(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val active = mutableSetOf<String>()
    private fun metadata(dir: File) = Properties().apply {
        File(dir, "usage.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
    private fun save(dir: File, data: Properties) {
        val temporary = File(dir, "usage.tmp")
        temporary.outputStream().use { data.store(it, null) }
        java.nio.file.Files.move(temporary.toPath(), File(dir, "usage.properties").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
    @Synchronized fun prepare(archive: File, name: String = archive.name, identity: String = "${archive.canonicalPath}|${archive.length()}|${archive.lastModified()}", sourcePath: String? = archive.path): ZipBrowseRequest {
        root.mkdirs()
        val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
        val directory = File(root, key)
        directory.mkdirs()
        val content = File(directory, "content")
        val data = metadata(directory)
        if (!File(directory, "ready").isFile || !content.isDirectory) {
            require(content.canonicalFile.parentFile == directory.canonicalFile)
            content.deleteRecursively()
            try {
                extract(archive, content)
                data.setProperty("lastRead", now().toString())
                data.setProperty("name", name)
                save(directory, data)
                File(directory, "ready").writeText("ready")
            } catch (failure: Throwable) {
                content.deleteRecursively()
                File(directory, "ready").delete()
                throw failure
            }
        }
        active += content.canonicalPath
        return ZipBrowseRequest(content.path, name, sourcePath)
    }
    @Synchronized fun close() { active.clear() }
    @Synchronized fun activate(path: String) { active += File(path).canonicalPath }
    fun isExtraction(file: File): Boolean = file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
    @Synchronized fun fileIdentity(file: File): String = if (owner(file) != null) "${file.canonicalPath}|${file.length()}" else "${file.canonicalPath}|${file.length()}|${file.lastModified()}"
    private fun owner(file: File): File? {
        val path = file.canonicalFile.toPath()
        return root.listFiles().orEmpty().firstOrNull { dir ->
            dir.isDirectory && path.startsWith(File(dir, "content").canonicalFile.toPath())
        }
    }
    @Synchronized fun touchFile(file: File, bookId: String? = null) {
        val dir = owner(file) ?: return
        val data = metadata(dir)
        data.setProperty("lastRead", now().toString())
        if (bookId != null) data.setProperty("book.$bookId", "true")
        save(dir, data)
    }
    @Synchronized fun touchBook(bookId: String) {
        root.listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
            val data = metadata(dir)
            if (data.getProperty("book.$bookId") != null) {
                data.setProperty("lastRead", now().toString()); save(dir, data)
            }
        }
    }
    @Synchronized fun cleanup(): Int {
        var removed = 0
        root.listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
            val content = File(dir, "content")
            val lastRead = metadata(dir).getProperty("lastRead")?.toLongOrNull() ?: dir.lastModified()
            if (content.isDirectory && content.canonicalPath !in active && now() - lastRead >= RETENTION_MS) {
                check(dir.canonicalFile.parentFile == root.canonicalFile && content.canonicalFile.parentFile == dir.canonicalFile)
                if (content.deleteRecursively()) { File(dir, "ready").delete(); removed++ }
            }
        }
        return removed
    }
    companion object {
        const val RETENTION_MS = 10L * 24 * 60 * 60 * 1000
        fun extract(archive: File, directory: File) {
            directory.mkdirs()
            val base = directory.canonicalFile
            var total = 0L
            ZipFile(archive).use { zip ->
                require(zip.size() <= 5000) { "压缩包文件过多" }
                zip.entries().asSequence().forEach { entry ->
                    val name = entry.name.replace('\\', '/')
                    require(!name.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(name)) { "压缩包路径无效" }
                    val file = File(base, name).canonicalFile
                    require(file != base && file.toPath().startsWith(base.toPath())) { "压缩包路径无效" }
                    if (entry.isDirectory) file.mkdirs() else {
                        file.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input -> file.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var size = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                size += count; total += count
                                require(size <= 64L * 1024 * 1024 && total <= 128L * 1024 * 1024) { "压缩包解压后过大" }
                                output.write(buffer, 0, count)
                            }
                        } }
                    }
                }
            }
        }
    }
}
