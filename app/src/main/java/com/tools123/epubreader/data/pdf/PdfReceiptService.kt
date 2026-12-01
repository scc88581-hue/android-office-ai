package com.tools123.epubreader.data.pdf

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*

/** Pending receipts contain only task IDs and survive offline periods and process restarts. */
class PdfReceiptService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            val prefs = receipts(this@PdfReceiptService)
            var retry = false
            for ((id, state) in prefs.all) {
                if (state != "pending") continue
                try {
                    RemotePdfTasks.confirmReceived(this@PdfReceiptService, id)
                    if (!prefs.edit().putString(id, "confirmed").commit()) retry = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    retry = true
                }
            }
            ensureActive()
            jobFinished(params, retry || prefs.all.containsValue("pending"))
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val JOB = 73103
        private fun receipts(c: Context) = c.getSharedPreferences("pdf-receipts", Context.MODE_PRIVATE)

        internal suspend fun received(c: Context, id: String) {
            val prefs = receipts(c)
            if (prefs.getString(id, null) == "confirmed") return
            check(prefs.edit().putString(id, "pending").commit())
            schedule(c)
            // Send immediately on an active connection. The persisted job covers interruptions.
            try {
                withTimeoutOrNull(5000) {
                    RemotePdfTasks.confirmReceived(c, id)
                    prefs.edit().putString(id, "confirmed").commit()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The pending receipt will retry in JobScheduler. */ }
        }

        internal fun resume(c: Context) {
            val prefs = receipts(c)
            if (!prefs.contains("migrated")) {
                val edit = prefs.edit()
                for (id in c.getSharedPreferences("pdf-ocr-outputs", Context.MODE_PRIVATE).all.keys) {
                    if (id.matches(Regex("[a-f0-9]{32}")) && !prefs.contains(id)) edit.putString(id, "pending")
                }
                check(edit.putBoolean("migrated", true).commit())
            }
            if (prefs.all.containsValue("pending")) schedule(c)
        }

        private fun schedule(c: Context) {
            val scheduler = c.getSystemService(JobScheduler::class.java)
            val info = JobInfo.Builder(JOB, ComponentName(c, PdfReceiptService::class.java))
                .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
            scheduler.schedule(info)
        }
    }
}
