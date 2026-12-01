package com.tools123.epubreader.data.document

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.tools123.epubreader.Tools123ReaderApp
import kotlinx.coroutines.*
import java.io.File

class ZipCleanupService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try { cleanup(application as Tools123ReaderApp) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("ZipCleanup", "Cleanup will retry on next run", e) }
            finally { jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(73102) == null) scheduler.schedule(JobInfo.Builder(73102, ComponentName(context, ZipCleanupService::class.java))
                .setPeriodic(24L * 60 * 60 * 1000).setPersisted(true).build())
        }
        suspend fun cleanup(app: Tools123ReaderApp) {
            app.container.zipArchives.cleanup()
            // Older versions kept ZIP staging files beside imported books. Keep the book and its reader resources.
            val root = File(app.filesDir, "books").canonicalFile
            val now = System.currentTimeMillis()
            // EPUB resources are reproducible from the indexed source, even after cache eviction.
            File(app.cacheDir, "epub-resources").listFiles().orEmpty().forEach { directory ->
                val book = app.container.db.bookDao().byId(directory.name)
                if (book == null || now - maxOf(book.addedAt, book.lastOpenedAt) >= ZipArchiveStore.RETENTION_MS) {
                    directory.deleteRecursively()
                }
            }
            app.container.db.bookDao().all().forEach { book ->
                if (now - maxOf(book.addedAt, book.lastOpenedAt) >= ZipArchiveStore.RETENTION_MS) {
                    val directory = File(root, book.id).canonicalFile
                    if (directory.parentFile == root && File(directory, "zip-source").isDirectory) {
                        val staging = File(directory, "zip-source").canonicalFile
                        if (staging.parentFile == directory && staging.deleteRecursively()) {
                            File(directory, "incoming.tmp").delete()
                            File(directory, "zip-book.epub").delete()
                        }
                    }
                }
            }
        }
    }
}
