package com.tools123.epubreader.data.document

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipArchiveStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private var now = 1_700_000_000_000L
    private fun archive(vararg entries: Pair<String, String>): File = temp.newFile("${java.util.UUID.randomUUID()}.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { output -> entries.forEach { (path, text) ->
            output.putNextEntry(ZipEntry(path)); output.write(text.toByteArray()); output.closeEntry()
        } }
    }
    @Test fun lists_all_content_including_multiple_books_and_nonbooks_without_converting() {
        val store = ZipArchiveStore(temp.newFolder()) { now }
        val zip = archive("one.epub" to "epub", "two.kf8" to "kindle", "images/a.png" to "image", "notes.txt" to "hello")
        val request = store.prepare(zip)
        assertEquals(zip.path, request.sourcePath)
        assertEquals("image", File(request.root, "images/a.png").readText())
        assertEquals(4, File(request.root).walkTopDown().count { it.isFile })
        assertTrue(zip.isFile)
    }
    @Test fun expires_at_ten_days_and_reextracts_without_deleting_original() {
        val store = ZipArchiveStore(temp.newFolder()) { now }
        val zip = archive("readme.txt" to "text")
        val first = store.prepare(zip)
        val identity = store.fileIdentity(File(first.root, "readme.txt"))
        store.close()
        now += ZipArchiveStore.RETENTION_MS - 1
        assertEquals(0, store.cleanup())
        now++
        assertEquals(1, store.cleanup())
        assertFalse(File(first.root).exists())
        assertTrue(zip.isFile)
        val second = store.prepare(zip)
        assertEquals("text", File(second.root, "readme.txt").readText())
        assertEquals(identity, store.fileIdentity(File(second.root, "readme.txt")))
    }
    @Test fun reading_imported_book_resets_expiry_but_browsing_does_not() {
        val root = temp.newFolder()
        val store = ZipArchiveStore(root) { now }
        val zip = archive("book.txt" to "text")
        val request = store.prepare(zip)
        store.touchFile(File(request.root, "book.txt"), "book-id")
        store.close()
        now += ZipArchiveStore.RETENTION_MS - 1
        store.prepare(zip); store.close()
        now++
        val restarted = ZipArchiveStore(root) { now }
        restarted.touchBook("book-id")
        assertEquals(0, restarted.cleanup())
        now += ZipArchiveStore.RETENTION_MS
        assertEquals(1, restarted.cleanup())
    }
    @Test fun active_directory_is_not_deleted_and_escape_paths_leave_no_partial_content() {
        val root = temp.newFolder()
        val store = ZipArchiveStore(root) { now }
        val request = store.prepare(archive("file.txt" to "text"))
        now += ZipArchiveStore.RETENTION_MS
        assertEquals(0, store.cleanup())
        store.close()
        assertEquals(1, store.cleanup())
        assertThrows(IllegalArgumentException::class.java) { store.prepare(archive("../escape.txt" to "bad")) }
        assertFalse(root.walkTopDown().any { it.name == "escape.txt" })
        assertFalse(File(request.root).exists())
    }
}
