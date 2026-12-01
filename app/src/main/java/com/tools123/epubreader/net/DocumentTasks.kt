package com.tools123.epubreader.net

import com.tools123.epubreader.BuildConfig
import com.tools123.epubreader.billing.DocumentAccess
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal object DocumentTasks {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
    private val translationClient = client.newBuilder().readTimeout(25, TimeUnit.SECONDS).build()
    private val pdfUploadClient = client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.MINUTES)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
    private val empty = ByteArray(0).toRequestBody(null)

    internal data class Reply(val code: Int, val text: String, val retryAfter: String?)

    internal suspend fun exchange(request: Request, pdfUpload: Boolean = false, download: java.io.File? = null, segment: ((Int, String) -> Unit)? = null): Reply =
        suspendCancellableCoroutine { pending ->
            val transport = when {
                pdfUpload -> pdfUploadClient
                request.header("Accept") == "text/event-stream" -> translationClient
                else -> client
            }
            val call = transport.newCall(request)
            pending.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = pending.resumeWith(Result.failure(e))
                override fun onResponse(call: Call, response: Response) = pending.resumeWith(runCatching {
                    response.use {
                        if (download != null && it.code == 200) {
                            val body = it.body ?: throw IOException("Missing result")
                            body.byteStream().use { input -> download.outputStream().use { out -> input.copyTo(out) } }
                            Reply(200, "", null)
                        } else if (it.code == 200 && it.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                            translationResult(it, segment)
                        } else Reply(it.code, it.body.orEmptyString(), it.header("Retry-After"))
                    }
                })
            })
        }

    private fun translationResult(response: Response, segment: ((Int, String) -> Unit)?): Reply {
        val source = response.body?.source() ?: throw IOException("Missing translation stream")
        var event = ""
        while (true) {
            val line = source.readUtf8Line() ?: throw IOException("Translation stream interrupted")
            when {
                line.isEmpty() -> event = ""
                line.startsWith("event:") -> event = line.substringAfter(':').trim()
                line.startsWith("data:") && event == "segment" && segment != null -> {
                    val data = JSONObject(line.substringAfter(':'))
                    segment(data.getInt("index"), data.getString("text"))
                }
                line.startsWith("data:") && (event == "result" || event == "failed") ->
                    return Reply(if (event == "result") 200 else 502, line.substringAfter(':').trimStart(), null)
            }
        }
    }

    private fun ResponseBody?.orEmptyString() = this?.string().orEmpty()

    suspend fun run(access: DocumentAccess, kind: String, body: RequestBody, segment: ((Int, String) -> Unit)? = null): JSONObject = withTimeout(300_000L) {
        if (kind == "translation" && !access.hasHostedAccess()) {
            if (currentCoroutineContext()[BrowserTranslationRequest] != null) throw BrowserTranslationAccessDenied()
            throw ModelHttpFailure(402, true, access.context.getString(com.tools123.epubreader.R.string.ai_subscription_required))
        }
        val key = UUID.randomUUID().toString().replace("-", "")
        val base = BuildConfig.MANAGED_AI + "/tasks/"
        val submit = access.authorizeHosted(Request.Builder().url(base + kind)).apply {
            if (kind == "translation") header("Accept", "text/event-stream")
        }.header("X-Request-ID", key).post(body).build()
        val poll = access.gatewayRequest(Request.Builder().url(base + key)).post(empty).build()
        var request = submit
        var failures = 0
        while (true) {
            val (code, raw) = try {
                exchange(request, segment = segment)
            } catch (error: IOException) {
                if (++failures > 4) throw error
                delay(failures * 1000L)
                continue
            }
            when (code) {
                200 -> return@withTimeout JSONObject(raw)
                202 -> {
                    require(JSONObject(raw).getString("id") == key)
                    request = poll
                    failures = 0
                    delay(1500)
                }
                402 -> {
                    if (currentCoroutineContext()[BrowserTranslationRequest] != null) throw BrowserTranslationAccessDenied()
                    throw ModelHttpFailure(code, true, "在线 AI 需要订阅")
                }
                429, 503 -> {
                    if (++failures > 5) throw IOException("Document service busy (HTTP $code)")
                    delay(failures * 1000L)
                }
                else -> throw IOException("Document service HTTP $code")
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    suspend fun translate(access: DocumentAccess, texts: List<String>, language: String, context: String?, glossary: String, sourceLanguage: String = "",
        onSegment: suspend (Int, String) -> Unit = { _, _ -> }): List<String> = coroutineScope {
        val data = JSONObject().put("language", language).put("texts", JSONArray(texts))
            .put("context", context.orEmpty()).put("glossary", glossary).put("sourceLanguage", sourceLanguage)
        val segments = Channel<Pair<Int, String>>(Channel.UNLIMITED)
        val emitted = mutableMapOf<Int, String>()
        val delivery = launch {
            for ((index, text) in segments) {
                if (index in texts.indices && text.isNotBlank() && emitted.put(index, text) != text) onSegment(index, text)
            }
        }
        val result = try {
            run(access, "translation", data.toString().toRequestBody("application/json".toMediaType())) { index, text ->
                segments.trySend(index to text)
            }.getJSONArray("texts")
        } finally {
            segments.close()
        }
        delivery.join()
        require(result.length() == texts.size)
        List(texts.size) { index ->
            result.getString(index).also { text ->
                require(text.isNotBlank())
                if (emitted[index] != text) onSegment(index, text)
            }
        }
    }
}
