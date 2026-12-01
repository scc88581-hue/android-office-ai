package com.tools123.epubreader.data.ocr

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import java.io.IOException
import java.util.concurrent.Executors

class OcrModelDownloadService : JobService() {
    private class Transfer {
        @Volatile var stopped = false
        @Volatile var call: Call? = null
        fun stop() { stopped = true; call?.cancel() }
        fun check() { if (stopped) throw IOException("Transfer paused") }
    }

    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val active = mutableMapOf<Int, Transfer>()

    override fun onStartJob(params: JobParameters): Boolean {
        val name = params.extras.getString("model") ?: return false
        val transfer = Transfer()
        active[params.jobId] = transfer
        pool.execute {
            var retry = false
            var error: IOException? = null
            try {
                DownloadedOcrModels.transfer(this, name, { transfer.call = it }, transfer::check)
            } catch (e: InvalidModelResponse) {
                error = e
            } catch (e: IOException) {
                retry = true
            } catch (e: Exception) {
                error = IOException("Cannot download model", e)
            }
            main.post {
                if (active[params.jobId] === transfer) {
                    active.remove(params.jobId)
                    error?.let { DownloadedOcrModels.failed(name, it) }
                    jobFinished(params, retry)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)?.stop()
        return true
    }

    override fun onDestroy() {
        active.values.forEach { it.stop() }
        active.clear()
        pool.shutdownNow()
        super.onDestroy()
    }
}
