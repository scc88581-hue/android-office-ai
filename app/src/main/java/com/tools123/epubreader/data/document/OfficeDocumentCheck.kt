package com.tools123.epubreader.data.document

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** Reject damaged OOXML archives before native import can wait for a repair dialog. */
object OfficeDocumentCheck {
    private val verified = object : LinkedHashMap<String, Boolean>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 32
    }
    private fun fingerprint(file: File, format: BookFormat): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return format.name + ":" + digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun validate(file: File, format: BookFormat) {
        val documentEntry = when (format) {
            BookFormat.DOCX -> "word/document.xml"
            BookFormat.XLSX -> "xl/workbook.xml"
            BookFormat.PPTX -> "ppt/presentation.xml"
            else -> return
        }
        // Hash compressed bytes instead of trusting size/mtime; changed files always get revalidated.
        val fingerprint = fingerprint(file, format)
        synchronized(verified) { if (verified[fingerprint] == true) return }
        ZipFile(file).use { zip ->
            require(zip.getEntry(documentEntry) != null) { "Missing $documentEntry in ${file.name}" }
            val buffer = ByteArray(64 * 1024)
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val crc = CRC32()
                var size = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        crc.update(buffer, 0, count)
                        size += count
                    }
                }
                require(size == entry.size && crc.value == entry.crc) {
                    "Corrupt Office archive ${file.name}: ${entry.name} (size/CRC mismatch)"
                }
            }
        }
        synchronized(verified) { verified[fingerprint] = true }
    }
}
