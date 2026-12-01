package com.tools123.epubreader.data.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

object PdfPlainText {

    fun pages(context: Context, pdf: File): List<String> {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(pdf).use { document ->
            require(document.numberOfPages <= 3000) { "PDF exceeds 3000 pages" }
            val stripper = PDFTextStripper()
            var total=0L
            return (1..document.numberOfPages).map { page ->
                stripper.startPage=page; stripper.endPage=page
                stripper.getText(document).also { total+=it.length; require(total<=4_000_000) { "Document text exceeds the 4 million character limit" } }
            }
        }
    }

    fun extract(context: Context, pdf: File): String {
        if (!pdf.isFile) return ""
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(pdf).use { document ->
            return PDFTextStripper().getText(document).trim()
        }
    }
}
