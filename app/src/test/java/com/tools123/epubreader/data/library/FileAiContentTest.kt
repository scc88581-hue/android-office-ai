package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileAiContentTest {
    @Test fun saveCreatesUniqueCopiesWithoutTouchingOriginal() {
        val root = Files.createTempDirectory("file-ai").toFile()
        try {
            val file = root.resolve("笔记.md").apply { writeText("original") }
            val input = FileAiContent.text(file, FileAiContent.bytes(file))
            val a = FileAiContent.saveCopy(file, input, "修改后的正文")
            val b = FileAiContent.saveCopy(file, input, "another")
            assertNotEquals(a, b)
            assertEquals("original", file.readText())
            assertEquals("修改后的正文", a.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun refusesStaleInputAndInvalidJson() {
        val root = Files.createTempDirectory("file-ai").toFile()
        try {
            val file = root.resolve("data.json").apply { writeText("{}") }
            val input = FileAiContent.text(file, FileAiContent.bytes(file))
            try { FileAiContent.saveCopy(file, input, "not json"); fail() } catch (_: IllegalArgumentException) { }
            file.writeText("{\"changed\":true}")
            try { FileAiContent.saveCopy(file, input, "{}"); fail() } catch (_: IllegalArgumentException) { }
            assertEquals(1, root.listFiles()!!.size)
        } finally { root.deleteRecursively() }
    }
    @Test fun doesNotSilentlyTruncateLongDocuments() {
        try { FileAiContent.validateLength("a".repeat(FileAiContent.MAX_CHARS + 1)); fail() }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun rejectsHighlyCompressedOversizedOfficeEntries() {
        val root = Files.createTempDirectory("file-ai-zip").toFile()
        try {
            val file = root.resolve("oversized.docx")
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                val block = ByteArray(1024 * 1024)
                repeat(17) { zip.write(block) }
                zip.closeEntry()
            }
            assertTrue(file.length() < FileAiContent.MAX_BYTES)
            try { FileAiContent.validateOfficeArchive(file); fail("oversized entry accepted") }
            catch (_: IllegalArgumentException) { }
        } finally { root.deleteRecursively() }
    }
}
