package com.tools123.epubreader.ui.reader

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftEditFileTest {
    @get:Rule val folder = TemporaryFolder()

    private fun document(text: String, entry: String = "word/document.xml"): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(entry))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
    }.toByteArray()

    private fun open(file: File) = CraftEditFile.open(file, CraftFileSave.fingerprint(file), CraftEngine.WORD)

    @Test fun replacesOriginalAndCleansStaging() {
        val source = folder.newFile("original.docx").apply { writeBytes(document("original")) }
        val edited = document("modified")
        open(source).use { session ->
            assertTrue(runCatching { open(source).close() }.isFailure)
            session.save(edited.inputStream())
        }
        assertArrayEquals(edited, source.readBytes())
        assertEquals(listOf(source), folder.root.listFiles()!!.toList())
        val secondEdit = document("edited after reopening")
        open(source).use { it.save(secondEdit.inputStream()) }
        assertArrayEquals(secondEdit, source.readBytes())
        assertEquals(listOf(source), folder.root.listFiles()!!.toList())
    }

    @Test fun savesAndValidatesEachReaderFormat() {
        for (engine in CraftEngine.entries) {
            val source = folder.newFile("document." + engine.extension)
            for (round in 1..2) {
                val bytes = when (engine) {
                    CraftEngine.PDF -> "%PDF-1.7\n$round".toByteArray()
                    CraftEngine.GRID -> document("$round", "xl/workbook.xml")
                    CraftEngine.DECK -> document("$round", "ppt/presentation.xml")
                    CraftEngine.WORD -> document("$round")
                }
                val expected = CraftFileSave.fingerprint(source)
                CraftEditFile.open(source, expected, engine).use { edit ->
                    assertTrue(runCatching { edit.save("invalid".byteInputStream()) }.isFailure)
                    assertEquals(expected, CraftFileSave.fingerprint(source))
                    assertEquals(edit.save(bytes.inputStream()), CraftFileSave.fingerprint(source))
                }
                assertArrayEquals(bytes, source.readBytes())
            }
        }
        assertEquals(4, folder.root.listFiles()!!.size)
    }

    @Test fun failedValidationOrExternalChangePreservesOriginal() {
        val initial = document("initial")
        val external = document("external")
        val source = folder.newFile("original.docx").apply { writeBytes(initial) }
        open(source).use { session ->
            assertTrue(runCatching { session.save(byteArrayOf(1).inputStream()) }.isFailure)
            assertArrayEquals(initial, source.readBytes())
            // Rename to simulate an editor that replaces the inode despite the advisory lock.
            val replacement = folder.newFile("other.docx").apply { writeBytes(external) }
            java.nio.file.Files.move(replacement.toPath(), source.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            assertTrue(runCatching { session.save(initial.inputStream()) }.isFailure)
            assertArrayEquals(external, source.readBytes())
        }
        assertEquals(listOf(source), folder.root.listFiles()!!.toList())
    }
}
