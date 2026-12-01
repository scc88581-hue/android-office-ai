package com.tools123.epubreader.data.document

import java.io.File

/**
 * The blank documents the Files page can create from its + button. Each one is a real, valid file
 * of its format with a single empty page, sheet or slide, so the matching engine opens it the same
 * way it opens an imported file — no special "new document" path in any engine.
 */
object NewDocuments {

    /** Formats the create group offers, in the order it lists them. */
    val CREATABLE = listOf(BookFormat.PDF)

    /** Write an empty document of [format] at [target], replacing anything already there. */
    fun write(target: File, format: BookFormat) {
        target.parentFile?.mkdirs()
        when (format) {
            BookFormat.PDF -> target.writeBytes(blankPdf())
            // One empty paragraph, one cell and one slide: the engines' editors need a body to
            // put the caret in, and an empty package is rejected as a broken file.
            BookFormat.DOCX -> OfficeWriters.writeDocx(target, listOf(""))
            BookFormat.XLSX -> OfficeWriters.writeXlsx(target, listOf(listOf("")))
            BookFormat.PPTX -> OfficeWriters.writePptx(target, listOf(""))
            else -> throw IllegalArgumentException("not a creatable format: $format")
        }
    }

    /** `label` for the create row: the format's own name, which reads the same in every locale. */
    fun label(format: BookFormat): String = when (format) {
        BookFormat.PDF -> "PDF"
        BookFormat.DOCX -> "DOC"
        BookFormat.PPTX -> "PPT"
        BookFormat.XLSX -> "XLSX"
        else -> format.storageExtension.uppercase()
    }

    /**
     * A one-page A4 PDF with nothing on it. Written by hand because the app has no PDF writer: the
     * xref offsets are the byte position of each object, and every byte here is ASCII so a
     * character count is that position.
     */
    private fun blankPdf(): ByteArray {
        val objects = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << >> /Contents 4 0 R >>\nendobj\n",
            "4 0 obj\n<< /Length 0 >>\nstream\n\nendstream\nendobj\n",
        )
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = objects.map { obj -> body.length.also { body.append(obj) } }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n")
        body.append("0000000000 65535 f \n")
        offsets.forEach { body.append("%010d 00000 n \n".format(java.util.Locale.ROOT, it)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.US_ASCII)
    }
}
