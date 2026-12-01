package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tools123.epubreader.BuildConfig
import com.tools123.epubreader.billing.DocumentAccess
import com.tools123.epubreader.data.ocr.DocumentOcr
import com.tools123.epubreader.net.DocumentTasks
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal data class RemotePdfTask(val file: File, val id: String, val stamp: String, val state: String, val done: Int, val total: Int)
internal data class PdfUploadProgress(val file: File, val sent: Long, val total: Long)

internal object RemotePdfTasks {
    private val submitLock = Mutex()
    private val reads = PdfReadThrottle()
    private val transfer = MutableStateFlow<PdfUploadProgress?>(null)
    val uploadProgress = transfer.asStateFlow()

    private fun pdfBody(file: File, size: Long, onSent: (Long)->Unit) = object : RequestBody() {
        override fun contentType() = "application/pdf".toMediaType()
        override fun contentLength() = size
        override fun writeTo(sink: BufferedSink) {
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var sent = 0L
                var lastUpdate = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    sink.write(buffer, 0, count)
                    sent += count
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (sent < size && now - lastUpdate >= 150) {
                        transfer.value = PdfUploadProgress(file,sent,size)
                        onSent(sent)
                        lastUpdate = now
                    }
                }
                sink.flush()
                if (sent != size) throw IOException("PDF size changed during upload")
                transfer.value = PdfUploadProgress(file,sent,size)
                onSent(sent)
            }
        }
    }
    private val empty = ByteArray(0).toRequestBody(null)
    private fun prefs(c: Context) = c.getSharedPreferences("remote-pdf-tasks", Context.MODE_PRIVATE)
    private fun stamp(f: File) = "${f.length()}:${f.lastModified()}"
    fun find(c: Context, f: File): RemotePdfTask? {
        val saved = prefs(c).getString(f.absolutePath,null) ?: return null
        val j = JSONObject(saved)
        if (j.getString("stamp") != stamp(f)) return null
        return RemotePdfTask(f,j.getString("id"),j.getString("stamp"),j.getString("status"),j.getInt("done"),j.getInt("total"))
    }
    fun list(c: Context) = prefs(c).all.keys.mapNotNull { find(c,File(it)) }
    private fun save(c: Context,t: RemotePdfTask) = t.also {
        val j = JSONObject().put("id",t.id).put("stamp",t.stamp).put("status",t.state).put("done",t.done).put("total",t.total)
        check(prefs(c).edit().putString(t.file.absolutePath,j.toString()).commit())
    }
    private suspend fun request(c: Context,t: RemotePdfTask,path: String,body: RequestBody=empty, download: File? = null): Pair<Int,JSONObject> {
        val req = DocumentAccess.get(c).gatewayRequest(Request.Builder().url(BuildConfig.MANAGED_AI+"/tasks/pdf"+path))
            .header("X-Request-ID",t.id).header("X-PDF-Pages",t.total.toString()).post(body).build()
        val upload = path.isEmpty()
        val (code, text) = if (upload || path.endsWith("/cancel")) DocumentTasks.exchange(req, pdfUpload = upload)
            else reads.read { DocumentTasks.exchange(req, download = download) }
        if (code == 429) throw IOException(c.getString(if (upload) com.tools123.epubreader.R.string.pdf_upload_busy else com.tools123.epubreader.R.string.pdf_results_busy))
        if (code != 404 && code !in 200..299) throw IOException("PDF OCR · HTTP $code")
        return code to (if (code==404 || download != null) JSONObject() else JSONObject(text))
    }
    suspend fun start(c: Context, file: File, replaceCompleted: String? = null, onSent: (Long)->Unit = {}): RemotePdfTask = withContext(Dispatchers.IO) {
        submitLock.withLock {
            val old = find(c,file)
            if (old?.state=="upload") {
                val recovered=refresh(c,old)
                if (recovered.state!="upload") return@withLock recovered
            }
            if (old != null && old.state !in listOf("upload","cancelled","expired","failed","delivered") && !(old.state == "done" && (replaceCompleted == null || old.id == replaceCompleted))) {
                val current = refresh(c, old)
                if (current.state !in listOf("expired","failed","cancelled","delivered")) return@withLock current
            }
            val total = ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { it.pageCount }
            }
            require(file.length() <= 128L*1024*1024 && total in 1..10000) { "PDF OCR · max 128 MiB / 10000 pages" }
            val t = if (old?.state=="upload") old else save(c,RemotePdfTask(file,UUID.randomUUID().toString().replace("-",""),stamp(file),"upload",0,total))
            val size = file.length()
            transfer.value=PdfUploadProgress(file,0,size)
            try {
                val (code, state) = request(c,t,"",pdfBody(file,size,onSent))
                check(code==200) { "PDF OCR · HTTP $code" }
                save(c,t.copy(state=state.getString("status"),done=state.getInt("done")))
            } catch (timeout: java.io.InterruptedIOException) {
                val recovered = try { refresh(c,t) } catch (_: IOException) { t }
                if (recovered.state=="upload") throw IOException(c.getString(com.tools123.epubreader.R.string.pdf_upload_timeout),timeout)
                recovered
            } finally {
                transfer.value=null
            }
        }
    }
    private suspend fun update(c: Context,t: RemotePdfTask,suffix:String): RemotePdfTask = withContext(Dispatchers.IO) {
        val (code,j) = request(c,t,"/"+t.id+suffix)
        if (code==404 && t.state=="upload" && suffix.isEmpty()) return@withContext t
        val next = if (code==404) t.copy(state="expired") else t.copy(state=j.getString("status"),done=j.getInt("done"))
        if (next!=t && find(c,t.file)?.id==t.id) save(c,next) else next
    }
    suspend fun confirmReceived(c: Context, id: String) {
        val req = DocumentAccess.get(c).gatewayRequest(Request.Builder().url(BuildConfig.MANAGED_AI+"/tasks/pdf/$id/received")).post(empty).build()
        val reply = DocumentTasks.exchange(req)
        if (reply.code != 200 || !JSONObject(reply.text).optBoolean("cleared")) {
            throw IOException("PDF receipt · HTTP ${reply.code}")
        }
    }

    suspend fun refresh(c: Context,t: RemotePdfTask) = update(c,t,"")
    suspend fun cancel(c: Context,t: RemotePdfTask) = update(c,t,"/cancel")
    suspend fun page(c: Context,t: RemotePdfTask,index:Int): JSONObject {
        val (code,result) = request(c,t,"/${t.id}/$index")
        check(code==200) { "PDF OCR · HTTP $code" }
        return result
    }
    suspend fun fill(c: Context,file:File,cache:OcrPageCache,renderer:PdfRenderer,missing:List<Int>,progress:(PdfProgress)->Unit, existing: RemotePdfTask?) {
        var t = if (existing == null) start(c,file) else refresh(c,existing)
        while (t.state in listOf("queued", "running")) {
            progress(PdfProgress(com.tools123.epubreader.R.string.remote_pdf_running, t.done, t.total))
            delay(2000)
            t = refresh(c, t)
        }
        if (t.state == "expired") throw IOException(c.getString(com.tools123.epubreader.R.string.remote_pdf_expired))
        check(t.state == "done") { "PDF OCR · ${t.state}" }
        progress(PdfProgress(com.tools123.epubreader.R.string.pdf_stage_fetch))
        val archive = File.createTempFile("ocr-result-", ".gz", c.cacheDir)
        try {
            val (code, _) = request(c, t, "/${t.id}/result", download = archive)
            if (code == 404) {
                refresh(c, t)
                throw IOException(c.getString(com.tools123.epubreader.R.string.pdf_result_unavailable))
            }
            val job = currentCoroutineContext()
            val wanted = missing.toHashSet()
            archive.inputStream().use { stream ->
                java.util.zip.GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).use { input ->
                    repeat(t.total) { i ->
                        job.ensureActive()
                        val line = input.readLine() ?: throw IOException("Incomplete OCR result")
                        if (i in wanted) {
                            val result = JSONObject(line)
                            renderer.openPage(i).use { page ->
                                val scale = 1600f / maxOf(page.width, page.height)
                                val sx = kotlin.math.round(page.width * scale).coerceAtLeast(1f) / result.getInt("width")
                                val sy = kotlin.math.round(page.height * scale).coerceAtLeast(1f) / result.getInt("height")
                                val lines = result.getJSONArray("lines")
                                cache.save(i, List(lines.length()) { n ->
                                    val row = lines.getJSONArray(n)
                                    DocumentOcr.PdfLine(RectF(row.getInt(0)*sx, row.getInt(1)*sy,
                                        row.getInt(2)*sx, row.getInt(3)*sy), row.getString(4))
                                })
                            }
                        }
                        progress(PdfProgress(com.tools123.epubreader.R.string.pdf_import_result, i + 1, t.total))
                    }
                    check(input.readLine() == null) { "Invalid OCR result length" }
                }
            }
            PdfReceiptService.received(c, t.id)
        } finally { archive.delete() }
    }
}
