package com.tools123.epubreader.data.ocr

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

internal class InvalidModelResponse(message: String) : IOException(message)

internal object DownloadedOcrModels {
    private val client = OkHttpClient.Builder().followRedirects(false).build()
    private val failures = ConcurrentHashMap<String, IOException>()
    private val writers = ConcurrentHashMap<String, Any>()

    private data class Model(val name: String, val digest: String, val size: Long, val target: File) {
        val part = File(target.parentFile, "$digest.part")
        val ready get() = target.isFile && target.length() == size
        val jobId = 0x41000000 or digest.take(6).toInt(16)
    }

    private fun model(context: Context, name: String): Model {
        val catalog = context.assets.open("ocr-models.json").bufferedReader().use { JSONObject(it.readText()) }
        val item = catalog.optJSONObject(name) ?: throw IOException("Unknown OCR model")
        val digest = item.getString("sha256")
        return Model(name, digest, item.getLong("size"), File(context.noBackupFilesDir, "ocr-weights/$digest"))
    }

    fun isCached(context: Context, name: String) = model(context, name).ready

    fun enqueue(context: Context, name: String) = enqueue(context, model(context, name))

    @Synchronized
    private fun enqueue(context: Context, model: Model) {
        if (model.ready) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(model.jobId) != null && !failures.containsKey(model.name)) return
        failures.remove(model.name)
        val job = JobInfo.Builder(model.jobId, ComponentName(context, OcrModelDownloadService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(PersistableBundle().apply { putString("model", model.name) })
            .build()
        if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) throw IOException("Cannot schedule model download")
    }

    fun get(context: Context, name: String, checkActive: () -> Unit = {},
            onDownload: (Long, Long) -> Unit = { _, _ -> }): File {
        val model = model(context, name)
        checkActive()
        enqueue(context, model)
        while (!model.ready) {
            checkActive()
            failures[name]?.let { throw it }
            onDownload(model.part.length().coerceAtMost(model.size), model.size)
            Thread.sleep(300)
        }
        return model.target
    }

    fun failed(name: String, cause: IOException) { failures[name] = cause }

    fun transfer(context: Context, name: String, registerCall: (Call) -> Unit, checkActive: () -> Unit) {
        val model = model(context, name)
        synchronized(writers.computeIfAbsent(model.digest) { Any() }) {
            checkActive()
            if (model.ready) return
            model.target.parentFile!!.mkdirs()
            if (model.part.length() > model.size) Files.delete(model.part.toPath())
            val offset = model.part.length()
            if (offset < model.size) {
                val access = context.assets.open("model-access.json").bufferedReader().use { JSONObject(it.readText()) }
                val url = access.getString("baseUrl").toHttpUrl().newBuilder()
                    .host("www.nibfox.com")
                    .addPathSegment(model.digest)
                    .build()
                if (!url.isHttps) throw InvalidModelResponse("HTTPS required")
                val request = Request.Builder().url(url)
                    .header("Authorization", "Bearer " + access.getString("token"))
                    .header("Accept-Encoding", "identity")
                if (offset > 0) request.header("Range", "bytes=$offset-")
                val call = client.newCall(request.build())
                registerCall(call)
                checkActive()
                call.execute().use { response ->
                    val append = response.code == 206
                    when {
                        append -> if (response.header("Content-Range") != "bytes $offset-${model.size - 1}/${model.size}") {
                            throw InvalidModelResponse("Unexpected model range")
                        }
                        response.code == 200 -> Unit // Older servers return the whole file.
                        response.code == 429 || response.code in 500..599 -> throw IOException("Model server temporarily unavailable")
                        else -> throw InvalidModelResponse("Model request failed (HTTP ${response.code})")
                    }
                    val body = response.body ?: throw IOException("Empty model response")
                    var written = if (append) offset else 0L
                    if (body.contentLength() >= 0 && body.contentLength() != model.size - written)
                        throw InvalidModelResponse("Unexpected model length")
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(model.part, append).buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                checkActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                if (written > model.size) throw InvalidModelResponse("Oversized model")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (written != model.size) throw IOException("Incomplete model response")
                }
            }
            val hash = MessageDigest.getInstance("SHA-256")
            model.part.inputStream().use { file ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val count = file.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            if (hash.digest().joinToString("") { "%02x".format(it) } != model.digest) {
                Files.delete(model.part.toPath())
                throw InvalidModelResponse("Model integrity check failed")
            }
            Files.move(model.part.toPath(), model.target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
