package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.R
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class PdfProgress(val stage: Int = R.string.pdf_stage_prepare, val done: Int = 0, val total: Int = 0, val bytes: Long = 0)

/** PDFBox and the EPUB writer stream variable-size output. Report bytes as they reach disk. */
internal suspend fun writePdfExport(file: File, stage: Int, progress: (PdfProgress) -> Unit, write: (OutputStream) -> Unit) {
    val job = currentCoroutineContext()
    progress(PdfProgress(stage))
    file.outputStream().use { output ->
        val counting = object : OutputStream() {
            var count = 0L
            override fun write(value: Int) { write(byteArrayOf(value.toByte())) }
            override fun write(data: ByteArray, off: Int, len: Int) {
                job.ensureActive()
                output.write(data, off, len)
                val previous = count
                count += len
                if (previous == 0L || previous / 262144 != count / 262144) progress(PdfProgress(stage, bytes = count))
            }
        }
        counting.buffered(65536).use(write)
        job.ensureActive()
    }
}
