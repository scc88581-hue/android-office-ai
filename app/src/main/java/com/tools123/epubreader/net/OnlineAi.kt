package com.tools123.epubreader.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tools123.epubreader.data.offline.ChatMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@kotlinx.serialization.Serializable
data class OnlineAiConfig(val endpoint: String = "", val model: String = "", val apiKey: String = "", val enabled: Boolean = false, val provider: String = "custom",
    val id: String = java.util.UUID.randomUUID().toString(), val name: String = "",
    val capabilities: Set<AiCapability> = setOf(AiCapability.CHAT, AiCapability.FILES),
    val capabilityModels: Map<AiCapability, String> = emptyMap()) {
    val isHosted get() = id == "powerreadr-hosted" && enabled && endpoint == com.tools123.epubreader.BuildConfig.MANAGED_AI
    fun modelFor(capability: AiCapability): String = capabilityModels[capability]?.trim()?.takeIf { it.isNotBlank() } ?: model.trim()
    fun forCapability(capability: AiCapability): OnlineAiConfig = copy(model = modelFor(capability))

    internal fun prefersAnthropic(): Boolean = ProviderAdapter(this).anthropic
    fun url(): HttpUrl = url(prefersAnthropic())
    internal fun url(anthropic: Boolean): HttpUrl {
        require(model.isNotBlank()) { "请填写模型名称" }
        return ProviderAdapter(this).chatUrl(anthropic)
    }

}

data class AiImage(val mime: String, val base64: String, val width: Int = 0, val height: Int = 0)

internal class ModelHttpFailure(val status: Int, val quota: Boolean, hint: String) : IOException("API 请求失败（HTTP $status）：$hint")

internal fun OnlineAiConfig.supportsWebTools() = enabled && model == "deepseek-flash" &&
    runCatching { url().host == "api.deepseek.com" }.getOrDefault(false)

internal fun OnlineAiConfig.isFlashCandidate() = enabled && model.trim().lowercase() in setOf(
    "deepseek-flash", "deepseek-v4.1-flash", "deepseek-v4.1-flash-1017")

internal fun OnlineAiConfig.bailianResponses() = url().takeIf {
    (it.host.endsWith(".maas.aliyuncs.com") || it.host in setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com")) &&
        (it.encodedPath.startsWith("/compatible-mode/v1/") || it.encodedPath.startsWith("/apps/anthropic/"))
}?.newBuilder()?.encodedPath("/compatible-mode/v1/responses")?.build()

internal fun OnlineAiConfig.canProbeWebSearch() = enabled && (isFlashCandidate() ||
    runCatching { bailianResponses() != null }.getOrDefault(false))

class OnlineAiClient(private val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(ApiUsageNotice).connectTimeout(30, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()) {
    suspend fun chat(config: OnlineAiConfig, messages: List<ChatMessage>, image: AiImage? = null, onPartial: ((String) -> Unit)? = null,
        onReasoning: ((String) -> Unit)? = null): String {
        return chatWithTools(config, messages, image, false, false, onPartial, emptySet(), onReasoning)
    }

    internal suspend fun chatWithTools(config: OnlineAiConfig, messages: List<ChatMessage>, image: AiImage?,
        search: Boolean, links: Boolean, onPartial: ((String) -> Unit)?, verified: Set<String> = emptySet(),
        onReasoning: ((String) -> Unit)? = null): String {
        require(!(search || links) || config.supportsWebTools() || ((!search || (config.canProbeWebSearch() && "search" in verified)) && (!links || (config.isFlashCandidate() && "links" in verified)))) { "当前模型不支持联网工具" }
        if ((search || links) && config.bailianResponses() != null) return bailianWeb(config, messages, search, links, onPartial).first
        val key = config.endpoint.trimEnd('/') to config.prefersAnthropic()
        val first = formats[key] ?: config.prefersAnthropic()
        return try {
            request(config, messages, image, first, search, links, onPartial, onReasoning = onReasoning).also { formats[key] = first }
        } catch (e: ModelHttpFailure) {
            if (e.status !in setOf(404, 405) || e.quota) throw e
            try {
                request(config, messages, image, !first, search, links, onPartial, onReasoning = onReasoning).also { formats[key] = !first }
            } catch (other: ModelHttpFailure) {
                if (other.status in setOf(404, 405)) throw e else throw other
            }
        }
    }

    internal suspend fun probeWeb(config: OnlineAiConfig, search: Boolean): Boolean {
        require(if (search) config.canProbeWebSearch() else config.isFlashCandidate())
        val prompt = if (search) "Search the live web for the latest Project Gutenberg release. Give the title and source in one sentence."
            else "Fetch https://www.gutenberg.org/ebooks/2701 and report its current title in one sentence."
        val messages = listOf(ChatMessage("user", prompt))
        if (config.bailianResponses() != null) return bailianWeb(config, messages, search, !search, null).second
        var executed = false
        request(config, messages, null, config.prefersAnthropic(), search, !search, null, inspect = { root ->
            val tool = if (search) "deepseek_web_search" else "deepseek_read_url"
            val blocks = (root["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val call = blocks.firstOrNull { it["type"]?.jsonPrimitive?.content == "server_tool_use" && it["name"]?.jsonPrimitive?.content == tool }
            val result = blocks.any { call != null && it["tool_use_id"] == call["id"] && it["content"] is JsonArray && (it["content"] as JsonArray).isNotEmpty() }
            val message = (root["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("message") as? JsonObject
            val calls = (message?.get("server_tool_calls") as? JsonArray).orEmpty().flatMap { (it.jsonObject["calls"] as? JsonArray).orEmpty() }
            executed = result || calls.any { it.jsonObject["type"]?.jsonPrimitive?.content == tool && it.jsonObject["status"]?.jsonPrimitive?.content == "completed" }
        })
        return executed
    }

    private suspend fun bailianWeb(config: OnlineAiConfig, messages: List<ChatMessage>, search: Boolean, links: Boolean,
        onPartial: ((String) -> Unit)?): Pair<String, Boolean> {
        val body = buildJsonObject {
            put("model", config.model)
            put("stream", onPartial != null)
            putJsonArray("input") { messages.forEach { add(buildJsonObject { put("role", it.role); put("content", it.text) }) } }
            putJsonArray("tools") {
                if (search) add(buildJsonObject { put("type", "web_search") })
                if (links) add(buildJsonObject { put("type", "web_extractor") })
            }
        }
        val req = Request.Builder().url(requireNotNull(config.bailianResponses()))
            .post(body.toString().toRequestBody("application/json".toMediaType())).apply { ApiAuth.BEARER.apply(this, config.apiKey) }.build()
        if (onPartial != null) return receive(req) { response, _, _ ->
            val source = requireNotNull(response.body).source()
            val text = StringBuilder()
            while (!source.exhausted()) {
                val line = source.readUtf8LineStrict(2L * 1024 * 1024)
                if (!line.startsWith("data:")) continue
                val data = line.substringAfter(':').trim()
                if (data == "[DONE]") break
                val event = Json.parseToJsonElement(data).jsonObject
                when (event["type"]?.jsonPrimitive?.content) {
                    "response.output_text.delta" -> {
                        text.append(event["delta"]?.jsonPrimitive?.content.orEmpty())
                        check(text.length <= 2_000_000)
                        onPartial(text.toString())
                    }
                    "response.completed" -> { check(text.isNotBlank()); return@receive text.toString() to true }
                    "response.failed", "response.incomplete", "error" -> error("联网回复未完成")
                }
            }
            error("联网回复中断")
        }
        return execute(req) { root, _, _ ->
            val output = (root["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val name = if (search) "web_search" else "web_extractor"
            val usage = (root["usage"] as? JsonObject)?.get("x_tools") as? JsonObject
            val count = (usage?.get(name) as? JsonObject)?.get("count")?.jsonPrimitive?.intOrNull ?: 0
            val executed = count > 0 || output.any { it["type"]?.jsonPrimitive?.content == "${name}_call" && it["status"]?.jsonPrimitive?.content == "completed" }
            val answer = output.filter { it["type"]?.jsonPrimitive?.content == "message" }
                .flatMap { (it["content"] as? JsonArray).orEmpty() }.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("")
            answer to (executed && answer.isNotBlank())
        }
    }

    private companion object {
        val formats = java.util.concurrent.ConcurrentHashMap<Pair<String, Boolean>, Boolean>()
    }

    private suspend fun request(config: OnlineAiConfig, messages: List<ChatMessage>, image: AiImage?, anthropic: Boolean, search: Boolean, links: Boolean, onPartial: ((String) -> Unit)?, inspect: ((JsonObject) -> Unit)? = null, onReasoning: ((String) -> Unit)? = null): String {
        val body = buildJsonObject {
            if (!config.isHosted) put("model", config.model.trim())
            put("stream", onPartial != null)
            if (search || links) putJsonArray("tools") {
                for (tool in listOfNotNull("deepseek_web_search".takeIf { search }, "deepseek_read_url".takeIf { links })) {
                    add(buildJsonObject { put("type", tool); if (anthropic) put("name", tool) })
                }
            }
            if (anthropic) {
                put("max_tokens", 4096)
                val system = messages.filter { it.role == "system" }.joinToString("\n\n") { it.text }
                if (system.isNotBlank()) put("system", system)
            }
            putJsonArray("messages") { messages.filter { it.role in (if (anthropic) setOf("user", "assistant") else setOf("system", "user", "assistant")) }.forEach {
                add(buildJsonObject {
                    put("role", it.role)
                    if (image != null && it === messages.lastOrNull { message -> message.role == "user" }) {
                        putJsonArray("content") {
                            add(buildJsonObject { put("type", "text"); put("text", it.text) })
                            add(buildJsonObject {
                                if (anthropic) {
                                    put("type", "image")
                                    putJsonObject("source") { put("type", "base64"); put("media_type", image.mime); put("data", image.base64) }
                                } else {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", "data:${image.mime};base64,${image.base64}") }
                                }
                            })
                        }
                    } else put("content", it.text)
                })
            } }
        }.toString()
        val request = Request.Builder().url(config.url(anthropic)).post(body.toRequestBody("application/json".toMediaType()))
            .apply { (if (anthropic) ApiAuth.ANTHROPIC else ApiAuth.BEARER).apply(this, config.apiKey) }.build()
        if (onPartial != null) return receive(request) { response, _, _ -> readChatStream(response, anthropic, onPartial, onReasoning) }
        return execute(request) { json, speed, started ->
            inspect?.invoke(json)
            val usage = json["usage"] as? JsonObject
            val count = (usage?.get(if (anthropic) "output_tokens" else "completion_tokens") as? JsonPrimitive)?.longOrNull
            if (count != null) speed?.report(count * 1e9 / (System.nanoTime() - started))
            if (anthropic) {
                check(json["stop_reason"]?.jsonPrimitive?.contentOrNull != "max_tokens") { "模型输出被截断，请缩短文件或修改要求后重试" }
                json["content"]?.jsonArray?.mapNotNull { block ->
                    block.jsonObject.takeIf { b -> b["type"]?.jsonPrimitive?.contentOrNull == "text" }
                        ?.get("text")?.jsonPrimitive?.contentOrNull
                }?.joinToString("\n")?.takeIf { text -> text.isNotBlank() } ?: error("API 未返回文本")
            } else {
            val choice = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: error("API 响应格式不兼容")
            check(choice["finish_reason"]?.jsonPrimitive?.contentOrNull != "length") { "模型输出被截断，请缩短文件或修改要求后重试" }
            when (val content = choice["message"]?.jsonObject?.get("content")) {
                is JsonPrimitive -> content.contentOrNull
                is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("\n")
                else -> null
            }?.takeIf { text -> text.isNotBlank() } ?: error("API 未返回文本")
            }
        }
    }

    internal suspend fun <T> execute(request: Request, parse: (JsonObject, com.tools123.epubreader.data.offline.TranslationSpeed?, Long) -> T): T {
        return receive(request) { response, speed, started ->
            val source = response.body?.source() ?: error("API 返回空响应")
            require(!source.request(2L * 1024 * 1024 + 1)) { "API 响应过大" }
            parse(Json.parseToJsonElement(source.readUtf8()).jsonObject, speed, started)
        }
    }

    internal suspend fun <T> receive(request: Request, consume: (Response, com.tools123.epubreader.data.offline.TranslationSpeed?, Long) -> T): T {
        return suspendCancellableCoroutine { continuation ->
            val speed = continuation.context[com.tools123.epubreader.data.offline.TranslationSpeed]
            val started = System.nanoTime()
            val browser = continuation.context[BrowserTranslationRequest]
            val call = client.newCall(if (browser == null) request else
                request.newBuilder().tag(BrowserTranslationRequest::class.java, browser).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(if (e is BrowserTranslationAccessDenied) e else IOException("API 网络请求失败，请检查地址和网络", e)) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val answer = response.use {
                            if (!it.isSuccessful) {
                                val detail = it.peekBody(8192).string().lowercase()
                                val quota = listOf("free quota exhausted", "insufficient_quota", "insufficientquota", "quota exhausted", "insufficient balance", "arrearage", "额度已用完").any(detail::contains)
                                val hint = when (it.code) {
                                    402 -> if (request.url.toString() == com.tools123.epubreader.BuildConfig.MANAGED_AI + "/chat/completions")
                                        "在线 AI 需要订阅" else "服务商要求付款"
                                    401 -> "密钥无效或已过期"
                                    403 -> "无访问权限，请检查模型权限及地域"
                                    404 -> "API 地址或模型 ID 不存在"
                                    429 -> "请求过于频繁或额度不足"
                                    in 500..599 -> "提供商服务暂时异常，请稍后重试"
                                    else -> "请检查地址、模型 ID 和账户额度"
                                }
                                throw ModelHttpFailure(it.code, quota, if (quota) "额度不足" else hint)
                            }
                            consume(it, speed.takeIf { continuation.isActive }, started)
                        }
                        if (continuation.isActive) continuation.resume(answer)
                    } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
                }
            })
        }
    }
}
