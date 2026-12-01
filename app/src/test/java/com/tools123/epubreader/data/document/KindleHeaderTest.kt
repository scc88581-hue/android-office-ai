package com.tools123.epubreader.data.document

import com.tools123.epubreader.ui.shelf.ShelfFiles
import com.tools123.epubreader.ui.shelf.ShelfFilter
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class KindleHeaderTest {
    private fun inspect(bytes: ByteArray): KindleHeader.Status {
        val file = File.createTempFile("kindle-header", ".mobi")
        return try { file.writeBytes(bytes); KindleHeader.inspect(file) } finally { file.delete() }
    }
    private fun header(encryption: Int = 0, offset: Int = 86): ByteArray =
        ByteBuffer.allocate(120).order(ByteOrder.BIG_ENDIAN).apply {
            position(60); put("BOOKMOBI".toByteArray())
            position(76); putShort(1); putInt(offset)
            position(98); putShort(encryption.toShort())
        }.array()

    @Test fun acceptsUnencryptedPalmDatabase() {
        assertEquals(KindleHeader.Status.READABLE, inspect(header()))
    }
    @Test fun rejectsEncryptionBeforeNativeParsing() {
        for (kind in listOf(1, 2)) assertEquals(KindleHeader.Status.ENCRYPTED, inspect(header(kind)))
    }
    @Test fun rejectsTruncatedOrInvalidRecordOffsets() {
        assertEquals(KindleHeader.Status.INVALID, inspect(ByteArray(20)))
        for (offset in listOf(0, 78, 119, -1)) {
            assertEquals(KindleHeader.Status.INVALID, inspect(header(offset = offset)))
        }
        assertEquals(KindleHeader.Status.INVALID, inspect(ByteArray(120)))
    }
    @Test fun kindleFilesAreRecognizedAndGroupedWithoutOfferingLossyEditing() {
        for ((name, format) in listOf("book.MOBI" to BookFormat.MOBI, "book.azw3" to BookFormat.AZW3)) {
            assertEquals(format, BookFormats.fromFileName(name))
            assertTrue(ShelfFiles.matches(format, ShelfFilter.EPUB))
            assertTrue(format.supportsFullTranslation)
            assertFalse(ShelfFiles.editable(format))
        }
        assertNull(BookFormats.fromFileName("book.kfx"))
    }
}
