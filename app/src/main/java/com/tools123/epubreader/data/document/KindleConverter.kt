package com.tools123.epubreader.data.document

import android.content.Context
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Native parsing runs in a disposable process, never inside the reader's VM. */
object KindleConverter {
    suspend fun convert(context: Context, source: File): File {
        if (source.length() > 128L * 1024 * 1024) {
            throw LocalizedException(text(R.string.error_document_too_large, source.extension.uppercase()))
        }
        when (KindleHeader.inspect(source)) {
            KindleHeader.Status.ENCRYPTED -> throw LocalizedException(text(R.string.error_kindle_drm))
            KindleHeader.Status.INVALID -> throw LocalizedException(text(R.string.error_kindle_invalid))
            KindleHeader.Status.READABLE -> Unit
        }
        val libraryDir = context.applicationInfo.nativeLibraryDir
        val worker = File(libraryDir, "libmobi_worker.so")
        if (!worker.isFile) throw LocalizedException(text(R.string.error_kindle_engine))
        val work = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "kindle-").toFile()
        val output = File(work, source.nameWithoutExtension + ".epub")
        val log = File(work, "conversion.log")
        val process = try {
            ProcessBuilder(worker.absolutePath, "-e", "-o", work.absolutePath, source.absolutePath)
                .apply {
                    environment()["LD_LIBRARY_PATH"] = libraryDir
                    redirectErrorStream(true)
                    redirectOutput(log)
                }.start()
        } catch (e: java.io.IOException) {
            work.deleteRecursively()
            throw LocalizedException(text(R.string.error_kindle_engine))
        }
        try {
            val exit = withTimeoutOrNull(60_000L) {
                while (process.isAlive) delay(100)
                process.exitValue()
            } ?: throw LocalizedException(text(R.string.error_kindle_timeout))
            if (exit == 2) throw LocalizedException(text(R.string.error_kindle_drm))
            if (exit != 0 || !output.isFile || output.length() == 0L) {
                throw LocalizedException(text(R.string.error_kindle_invalid))
            }
            val result = File.createTempFile("kindle-", ".epub", context.cacheDir)
            output.copyTo(result, overwrite = true)
            return result
        } finally {
            if (process.isAlive) process.destroyForcibly()
            // Reap before cleanup so a cancelled worker cannot recreate output.
            process.waitFor()
            work.deleteRecursively()
        }
    }
}
