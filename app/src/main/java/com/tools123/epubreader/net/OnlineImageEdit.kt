package com.tools123.epubreader.net

import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object OnlineImageEdit {
    private val http = OkHttpClient.Builder().addInterceptor(ApiUsageNotice).callTimeout(4, TimeUnit.MINUTES).readTimeout(4, TimeUnit.MINUTES)
        .followRedirects(false).followSslRedirects(false).build()

    suspend fun edit(config: OnlineAiConfig, image: ByteArray, mime: String, prompt: String): ByteArray = withContext(Dispatchers.IO) {
        val adapter = ProviderAdapter(config)
        val body = if (config.isHosted) buildJsonObject {
            put("operation", "image_edit")
            put("prompt", prompt)
            put("image", "data:$mime;base64," + Base64.encodeToString(image, Base64.NO_WRAP))
        }.toString().toRequestBody("application/json".toMediaType()) else if (adapter.nativeImageEdit) {
            val content = buildJsonArray {
                add(buildJsonObject { put("image", "data:$mime;base64," + Base64.encodeToString(image, Base64.NO_WRAP)) })
                add(buildJsonObject { put("text", prompt) })
            }
            buildJsonObject {
                put("model", config.model)
                putJsonObject("input") { putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", content) }) } }
                putJsonObject("parameters") { put("n", 1) }
            }.toString().toRequestBody("application/json".toMediaType())
        } else MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", config.model).addFormDataPart("prompt", prompt)
            .addFormDataPart("image", if (mime == "image/png") "source.png" else "source.jpg", image.toRequestBody(mime.toMediaType())).build()
        val request = Request.Builder().url(if (config.isHosted) config.endpoint.trimEnd('/') + "/chat/completions" else adapter.imageEditUrl.toString()).post(body).apply { ApiAuth.BEARER.apply(this, config.apiKey) }.build()
        val root = Json.parseToJsonElement(bytes(request).decodeToString()).jsonObject
        val data = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject
        val choice = ((root["output"] as? JsonObject)?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
        val content = (choice?.get("message") as? JsonObject)?.get("content") as? JsonArray
        val link = data?.get("url")?.jsonPrimitive?.contentOrNull ?: content?.firstNotNullOfOrNull {
            (it as? JsonObject)?.get("image")?.jsonPrimitive?.contentOrNull
        }
        val encoded = data?.get("b64_json")?.jsonPrimitive?.contentOrNull
        val result = when {
            encoded != null -> Base64.decode(encoded, Base64.DEFAULT)
            link != null -> {
                val url = link.toHttpUrl()
                require(url.isHttps || (adapter.nativeImageEdit && url.host.endsWith(".aliyuncs.com"))) { "图片下载地址无效" }
                bytes(Request.Builder().url(url.newBuilder().scheme("https").build()).build())
            }
            else -> error("模型没有返回编辑后的图片")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(result, 0, result.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "服务返回的数据不是可读图片" }
        result
    }

    private suspend fun bytes(request: Request): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("图片请求失败，请检查网络后重试", e))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val data = response.use {
                        if (!it.isSuccessful) {
                            val detail = it.peekBody(4096).string().lowercase()
                            val quota = "quota" in detail || "arrearage" in detail
                            throw ModelHttpFailure(it.code, quota, if (quota) "图片额度不足" else "请检查图片编辑模型、权限和接口地址")
                        }
                        val source = it.body?.source() ?: error("服务返回空结果")
                        require(!source.request(32L * 1024 * 1024 + 1)) { "图片响应过大" }
                        source.readByteArray()
                    }
                    if (continuation.isActive) continuation.resume(data)
                } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
            }
        })
    }
}
