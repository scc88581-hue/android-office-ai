package com.tools123.epubreader.net

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object OnlineSpeechAudio {
    private val client = OkHttpClient.Builder().addInterceptor(ApiUsageNotice).followRedirects(false).followSslRedirects(false)
        .callTimeout(60, TimeUnit.SECONDS).build()

    private val dashScopeLanguages = mapOf("ja" to "Japanese", "zh" to "Chinese", "en" to "English",
        "ko" to "Korean", "de" to "German", "fr" to "French", "es" to "Spanish", "it" to "Italian",
        "pt" to "Portuguese", "ru" to "Russian")

    suspend fun fetch(config: OnlineAiConfig, text: String, language: String = "und"): ByteArray {
        val adapter = ProviderAdapter(config)
        val protocol = if (config.isHosted) SpeechProtocol.DASHSCOPE else adapter.speech
        val body = buildJsonObject {
            if (config.isHosted) put("operation", "speech") else if (protocol != SpeechProtocol.GOOGLE) put("model", config.model)
            when (protocol) {
                SpeechProtocol.DASHSCOPE -> putJsonObject("input") {
                    put("text", text); put("voice", "Cherry"); put("language_type", dashScopeLanguages[language.substringBefore('-')] ?: "Auto")
                }
                SpeechProtocol.MINIMAX -> {
                    put("text", text); put("stream", false); put("output_format", "hex")
                    putJsonObject("voice_setting") { put("voice_id", "English_expressive_narrator") }
                    putJsonObject("audio_setting") { put("format", "mp3") }
                }
                SpeechProtocol.GOOGLE -> {
                    putJsonObject("input") { put("text", text) }
                    putJsonObject("voice") {
                        put("name", config.model)
                        put("languageCode", config.model.split('-').take(2).joinToString("-"))
                    }
                    putJsonObject("audioConfig") { put("audioEncoding", "MP3") }
                }
                SpeechProtocol.OPENAI -> {
                    put("input", text); put("voice", "alloy"); put("response_format", "mp3")
                }
            }
        }
        val request = Request.Builder().url(if (config.isHosted) config.url() else adapter.speechUrl)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .apply { (if (protocol == SpeechProtocol.GOOGLE) ApiAuth.GOOGLE else ApiAuth.BEARER).apply(this, config.apiKey) }.build()
        return decode(bytes(request)) { link ->
            val url = link.toHttpUrl()
            require((url.isHttps || (protocol == SpeechProtocol.DASHSCOPE && url.host.endsWith(".aliyuncs.com"))) && url.username.isEmpty() && url.password.isEmpty()) {
                "服务未返回有效的音频地址"
            }
            bytes(Request.Builder().url(url.newBuilder().scheme("https").build()).build())
        }
    }

    internal suspend fun decode(result: ByteArray, download: suspend (String) -> ByteArray): ByteArray {
        val first = result.firstOrNull { it.toInt() !in listOf(9, 10, 13, 32) }
        val audio = if (first == '{'.code.toByte()) {
            val root = Json.parseToJsonElement(result.decodeToString()).jsonObject
            val data = root["data"] as? JsonObject
            val output = root["output"] as? JsonObject
            val nested = (output?.get("audio") ?: root["audio"]) as? JsonObject
            fun field(obj: JsonObject?, name: String) =
                (obj?.get(name) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
            val mini = field(data, "audio")
            val url = field(nested, "url") ?: field(root, "audio_url") ?: field(root, "url") ?: field(data, "url")
                ?: mini?.takeIf { it.startsWith("https://") }
            val encoded = field(root, "audioContent") ?: field(nested, "data")
            when {
                url != null -> download(url)
                encoded != null -> java.util.Base64.getDecoder().decode(encoded)
                mini != null -> {
                    require(mini.length % 2 == 0) { "无效的十六进制音频" }
                    ByteArray(mini.length / 2) { i ->
                        ((mini[i * 2].digitToInt(16) shl 4) or mini[i * 2 + 1].digitToInt(16)).toByte()
                    }
                }
                else -> error("服务未返回音频或下载地址")
            }
        } else result
        val header = audio.take(12).toByteArray().decodeToString()
        require(audio.size > 44 && (header.startsWith("RIFF") && header.endsWith("WAVE") || header.startsWith("ID3") ||
            header.startsWith("OggS") || header.startsWith("fLaC") || header.contains("ftyp") ||
            audio[0] == 0xff.toByte() && audio[1].toInt() and 0xe0 == 0xe0)) { "服务未返回可播放的音频" }
        return audio
    }

    private suspend fun bytes(request: Request): ByteArray = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(IOException("朗读网络请求失败", e))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) {
                            val detail = it.peekBody(4096).string().lowercase()
                            val quota = listOf("quota exhausted","insufficient_quota","arrearage").any(detail::contains)
                            throw ModelHttpFailure(it.code, quota, if (quota) "额度不足" else "请检查语音模型与接口权限")
                        }
                        val source = it.body?.source() ?: error("服务未返回音频")
                        require(!source.request(12L * 1024 * 1024 + 1)) { "语音数据过大" }
                        source.readByteArray()
                    }
                    if (cont.isActive) cont.resume(result)
                } catch (e: Exception) { if (cont.isActive) cont.resumeWithException(e) }
            }
        })
    }
}
