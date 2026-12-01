package com.tools123.epubreader.net

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ModelCatalogFailure(val status: Int? = null) : IOException("Model catalog unavailable${status?.let { " (HTTP $it)" }.orEmpty()}")

/** Fetches model IDs only. Listing does not imply that a model supports any particular capability. */
class OnlineAiModelCatalog(private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).build()) {
    suspend fun fetch(config: OnlineAiConfig): List<String> {
        val adapter = ProviderAdapter(config)
        val request = Request.Builder().url(adapter.catalogUrl).apply { adapter.catalogAuth.apply(this, config.apiKey) }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(ModelCatalogFailure())
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val models = response.use {
                            if (!it.isSuccessful) throw ModelCatalogFailure(it.code)
                            val source = it.body?.source() ?: throw ModelCatalogFailure()
                            if (source.request(2L * 1024 * 1024 + 1)) throw ModelCatalogFailure()
                            parse(source.readUtf8())
                        }
                        if (continuation.isActive) continuation.resume(models)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e as? ModelCatalogFailure ?: ModelCatalogFailure())
                    }
                }
            })
        }
    }
    companion object {
        internal fun parse(body: String): List<String> = Json.parseToJsonElement(body).jsonObject["data"]
            ?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            ?.distinct()?.sorted() ?: throw ModelCatalogFailure()
    }
}
