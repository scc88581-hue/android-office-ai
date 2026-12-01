package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.document.OfficeDocumentCheck
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Lock a sibling marker: locking the document itself would interfere with reading or replacing it. */
internal class CraftEditFile private constructor(
    private val source: File,
    private val expected: String,
    private val engine: CraftEngine,
    private val marker: File,
    private val channel: FileChannel,
    private val stage: File,
) : Closeable {
    companion object {
        fun open(source: File, expected: String, engine: CraftEngine): CraftEditFile {
            require(source.extension.equals(engine.extension, true))
            val key = UUID.nameUUIDFromBytes(source.canonicalPath.toByteArray())
            val marker = File(source.absoluteFile.parentFile, ".nibfox-$key.lock")
            val path = marker.toPath()
            try { Files.createFile(path) } catch (_: FileAlreadyExistsException) { }
            fun identity() = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val before = identity()
            check(before.isRegularFile)
            val channel = FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
            var owned = false
            try {
                val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
                check(lock != null && identity().fileKey() == before.fileKey()) { "Document is already being edited" }
                owned = true
                check(CraftFileSave.fingerprint(source) == expected) { "Document changed on disk. Reopen it or export a copy." }
                val stage = File(source.absoluteFile.parentFile, ".nibfox-$key.tmp")
                // Reclaim a previous interrupted save only after acquiring the document lock.
                Files.deleteIfExists(stage.toPath())
                Files.createFile(stage.toPath())
                return CraftEditFile(source, expected, engine, marker, channel, stage)
            } catch (failure: Throwable) {
                try { if (owned) marker.delete() } finally { channel.close() }
                throw failure
            }
        }
    }

    @Synchronized
    fun save(input: InputStream): String {
        check(channel.isOpen)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        stage.outputStream().use { output ->
            require(input.copyTo(java.security.DigestOutputStream(output, digest)) > 0)
            output.fd.sync()
        }
        if (engine == CraftEngine.PDF) {
            val header = ByteArray(5)
            stage.inputStream().use { java.io.DataInputStream(it).readFully(header) }
            require(header.decodeToString() == "%PDF-") { "Invalid PDF" }
        } else OfficeDocumentCheck.validate(stage, engine.format)
        check(CraftFileSave.fingerprint(source) == expected) { "Document changed on disk. Export a copy to keep your edits." }
        Files.move(stage.toPath(), source.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        close()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    override fun close() {
        if (channel.isOpen) {
            try {
                stage.delete()
                marker.delete()
            } finally { channel.close() }
        }
    }
}
