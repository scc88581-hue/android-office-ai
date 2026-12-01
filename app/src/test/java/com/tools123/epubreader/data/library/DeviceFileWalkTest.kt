package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.BookFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceFileWalkTest {

    @Test
    fun walk_finds_pdfs_and_skips_android_and_other_types() {
        val root = File.createTempFile("device-files", "").apply {
            delete()
            mkdirs()
        }
        try {
            File(root, "Download").apply { mkdirs() }
            File(root, "Download/notes.pdf").writeBytes(byteArrayOf(1))
            File(root, "Download/sheet.xlsx").writeBytes(byteArrayOf(1))
            File(root, "Android").apply { mkdirs() }
            File(root, "Android/secret.pdf").writeBytes(byteArrayOf(1))
            File(root, ".hidden").apply { mkdirs() }
            File(root, ".hidden/skip.pdf").writeBytes(byteArrayOf(1))
            val found = DeviceFileWalk.files(root, setOf(BookFormat.PDF))
            assertEquals(listOf("notes.pdf"), found.map { it.file.name })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun search_matches_name_or_folder() {
        assertTrue(DeviceFileWalk.matches("note", "Notes.pdf", "Download"))
        assertTrue(DeviceFileWalk.matches("down", "a.pdf", "Download"))
        assertFalse(DeviceFileWalk.matches("pptx", "a.pdf", "Download"))
        assertTrue(DeviceFileWalk.matches("  ", "a.pdf", "Download"))
    }

    @Test
    fun bytes_use_kb_and_mb() {
        assertEquals("12 B", DeviceFileWalk.formatBytes(12))
        assertEquals("2 KB", DeviceFileWalk.formatBytes(2048))
        assertEquals("1.5 MB", DeviceFileWalk.formatBytes(1024L * 1024L * 3 / 2))
    }
}
