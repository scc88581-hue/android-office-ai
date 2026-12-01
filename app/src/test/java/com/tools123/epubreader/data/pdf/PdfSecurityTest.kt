package com.tools123.epubreader.data.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class PdfSecurityTest {

    @Test
    fun password_round_trip_locks_and_opens() {
        val dir = createTempDir(prefix = "pdf-lock")
        val source = File(dir, "plain.pdf")
        val locked = File(dir, "locked.pdf")
        val opened = File(dir, "open.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(source)
        }
        PDDocument.load(source).use { document ->
            PdfToolkit.protect(document, "secret")
            document.save(locked)
        }
        try {
            PDDocument.load(locked).use { }
            fail("opened without the password")
        } catch (_: InvalidPasswordException) {
        }
        PDDocument.load(locked, "secret").use { document ->
            assertTrue(document.isEncrypted)
            PdfToolkit.removeProtection(document)
            document.save(opened)
        }
        PDDocument.load(opened).use { document ->
            assertFalse(document.isEncrypted)
        }
    }
}
