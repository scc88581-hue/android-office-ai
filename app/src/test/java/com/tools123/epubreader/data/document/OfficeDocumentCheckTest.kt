package com.tools123.epubreader.data.document

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeDocumentCheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun document(entryName: String = "word/document.xml"): java.io.File {
        val file = tmp.newFile()
        val data = "<document>VALID-CONTENT</document>".toByteArray()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(entryName).apply {
                method = ZipEntry.STORED
                size = data.size.toLong()
                crc = CRC32().apply { update(data) }.value
            })
            zip.write(data)
            zip.closeEntry()
        }
        return file
    }

    @Test fun acceptsOriginalOfficeContainers() {
        OfficeDocumentCheck.validate(document(), BookFormat.DOCX)
        OfficeDocumentCheck.validate(document("xl/workbook.xml"), BookFormat.XLSX)
        OfficeDocumentCheck.validate(document("ppt/presentation.xml"), BookFormat.PPTX)
    }

    @Test fun rejectsCorruptEntryEvenWhenZipDirectoryIsReadable() {
        val file = document()
        OfficeDocumentCheck.validate(file, BookFormat.DOCX)
        val originalTime = file.lastModified()
        val bytes = file.readBytes()
        val offset = String(bytes, Charsets.ISO_8859_1).indexOf("VALID-CONTENT")
        check(offset >= 0)
        bytes[offset] = 'X'.code.toByte()
        file.writeBytes(bytes)
        file.setLastModified(originalTime) // Same path, size and mtime must not bypass content validation.
        assertThrows(IllegalArgumentException::class.java) { OfficeDocumentCheck.validate(file, BookFormat.DOCX) }
    }

    @Test fun rejectsWrongContainerButLeavesPdfAlone() {
        val file = document("xl/workbook.xml")
        assertThrows(IllegalArgumentException::class.java) { OfficeDocumentCheck.validate(file, BookFormat.DOCX) }
        OfficeDocumentCheck.validate(tmp.newFile().apply { writeText("%PDF-1.7") }, BookFormat.PDF)
    }
}
