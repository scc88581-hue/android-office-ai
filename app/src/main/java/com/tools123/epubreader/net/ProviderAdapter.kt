package com.tools123.epubreader.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal enum class SpeechProtocol { OPENAI, DASHSCOPE, MINIMAX, GOOGLE }

internal enum class ApiAuth {
    BEARER, ANTHROPIC, GOOGLE;

    fun apply(builder: Request.Builder, key: String) {
        if (this == ANTHROPIC) builder.header("anthropic-version", "2023-06-01")
        if (key.isBlank()) return
        when (this) {
            BEARER -> builder.header("Authorization", "Bearer " + key.trim())
            ANTHROPIC -> builder.header("x-api-key", key.trim())
            GOOGLE -> builder.header("x-goog-api-key", key.trim())
        }
    }
}

/** Resolves wire protocols independently for each operation on the same endpoint. */
internal class ProviderAdapter(private val config: OnlineAiConfig) {
    private val address = config.endpoint.trim().toHttpUrl().also {
        val localGateway = config.endpoint == "http://127.0.0.1:18491/v1" && config.endpoint == com.tools123.epubreader.BuildConfig.MANAGED_AI
        require((it.isHttps || localGateway) && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null) {
            "请输入 HTTPS API 地址，不要在地址中包含密钥或查询参数"
        }
    }
    private val dashScope = address.host.endsWith(".maas.aliyuncs.com") ||
        address.host in setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com")
    val anthropic = address.pathSegments.lastOrNull { it.isNotEmpty() } == "messages" ||
        "anthropic" in address.pathSegments || address.host == "api.anthropic.com" || config.provider == "anthropic"

    fun chatUrl(messages: Boolean = anthropic): HttpUrl {
        var path = address.encodedPath.trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/messages")
        if (messages && (path.isEmpty() || path.endsWith("/anthropic"))) path += "/v1"
        return address.newBuilder().encodedPath(path + if (messages) "/messages" else "/chat/completions").build()
    }

    private val sharedCatalog = address.host.endsWith(".maas.aliyuncs.com") &&
        chatUrl().encodedPath == "/apps/anthropic/v1/messages"
    val catalogUrl: HttpUrl get() {
        val prefix = chatUrl().encodedPath.removeSuffix(if (anthropic) "/messages" else "/chat/completions")
        return address.newBuilder().encodedPath(if (sharedCatalog) "/compatible-mode/v1/models" else "$prefix/models").build()
    }
    val catalogAuth get() = if (anthropic && !sharedCatalog) ApiAuth.ANTHROPIC else ApiAuth.BEARER

    val nativeImageEdit = dashScope && config.model.startsWith("qwen-image")
    val imageEditUrl: HttpUrl get() = if (nativeImageEdit) multimodalUrl else address.newBuilder()
        .encodedPath(catalogUrl.encodedPath.removeSuffix("/models").removeSuffix("/images/edits") + "/images/edits").build()
    val structuredOcr get() = dashScope && (config.model.startsWith("qwen-vl-ocr") || config.model.startsWith("qwen3.5-ocr"))
    val speech = when {
        dashScope && config.model.startsWith("qwen") -> SpeechProtocol.DASHSCOPE
        address.host in setOf("api.minimax.io", "api.minimaxi.com", "api.minimax.chat") -> SpeechProtocol.MINIMAX
        address.host == "texttospeech.googleapis.com" -> SpeechProtocol.GOOGLE
        else -> SpeechProtocol.OPENAI
    }
    val multimodalUrl: HttpUrl get() = address.newBuilder().encodedPath("/api/v1/services/aigc/multimodal-generation/generation").build()
    val speechUrl: HttpUrl get() = when (speech) {
        SpeechProtocol.DASHSCOPE -> multimodalUrl
        SpeechProtocol.MINIMAX -> address.newBuilder().encodedPath("/v1/t2a_v2").build()
        SpeechProtocol.GOOGLE -> address.newBuilder().encodedPath("/v1/text:synthesize").build()
        SpeechProtocol.OPENAI -> address.newBuilder().encodedPath(address.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
            .removeSuffix("/messages").removeSuffix("/audio/speech") + "/audio/speech").build()
    }
}
