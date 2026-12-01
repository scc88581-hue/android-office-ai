package com.tools123.epubreader.net

import kotlinx.serialization.json.*
import okhttp3.Response

/** Consume one SSE event at a time on the HTTP callback thread. */
internal fun readChatStream(response: Response, anthropic: Boolean, onPartial: (String) -> Unit,
    onReasoning: ((String) -> Unit)? = null): String {
    val source = response.body?.source() ?: error("API 返回空响应")
    if (response.header("Content-Type").orEmpty().contains("application/json", true)) {
        require(!source.request(2L * 1024 * 1024 + 1)) { "API 响应过大" }
        val root = Json.parseToJsonElement(source.readUtf8()).jsonObject
        val message = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
        reasoningOf(root, message, anthropic)?.takeIf { it.isNotBlank() }?.let { onReasoning?.invoke(it) }
        val value = if (anthropic) root["content"] else message?.get("content")
        return when (value) {
            is JsonArray -> value.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            is JsonPrimitive -> value.content
            else -> ""
        }.also { check(it.isNotBlank()) { "API 未返回文本" }; onPartial(it) }
    }
    val answer = StringBuilder()
    val thinking = StringBuilder()
    val data = StringBuilder()
    var finished = false
    var published = 0
    var publishedThink = 0
    var lastUpdate = 0L
    fun publishThink(force: Boolean) {
        val sink = onReasoning ?: return
        if (thinking.length == publishedThink) return
        val now = System.nanoTime()
        if (!force && now - lastUpdate < 40_000_000L) return
        sink(thinking.toString()); publishedThink = thinking.length; lastUpdate = now
    }
    fun event() {
        if (data.isEmpty()) return
        val payload = data.toString()
        data.clear()
        if (payload.trim() == "[DONE]") { finished = true; return }
        val root = Json.parseToJsonElement(payload).jsonObject
        check("error" !in root) { "模型中断了回复，请重试" }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val delta = (if (anthropic) root["delta"] else choice?.get("delta")) as? JsonObject
        val chunk = delta?.get(if (anthropic) "text" else "content") as? JsonPrimitive
        chunk?.contentOrNull?.let(answer::append)
        val thought = if (anthropic) {
            when (root["type"]?.jsonPrimitive?.contentOrNull) {
                "content_block_delta" -> delta?.get("thinking")?.jsonPrimitive?.contentOrNull
                "content_block_start" -> (root["content_block"] as? JsonObject)?.get("thinking")?.jsonPrimitive?.contentOrNull
                else -> null
            }
        } else listOf("reasoning_content", "reasoning")
            .firstNotNullOfOrNull { delta?.get(it)?.jsonPrimitive?.contentOrNull }
        thought?.let(thinking::append)
        check(answer.length <= 2_000_000 && thinking.length <= 2_000_000) { "回复过长" }
        val reason = (choice?.get("finish_reason") ?: delta?.get("stop_reason")) as? JsonPrimitive
        check(reason?.contentOrNull !in listOf("length", "max_tokens")) { "模型输出达到长度限制" }
        if (root["type"]?.jsonPrimitive?.contentOrNull == "message_stop" || reason?.contentOrNull != null) finished = true
        publishThink(false)
        val now = System.nanoTime()
        if (answer.length != published && now - lastUpdate >= 40_000_000L) {
            onPartial(answer.toString()); published = answer.length; lastUpdate = now
        }
    }
    while (!finished && !source.exhausted()) {
        val line = source.readUtf8LineStrict(2L * 1024 * 1024)
        if (line.isEmpty()) event()
        else if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.substring(5).removePrefix(" "))
            require(data.length <= 2_000_000) { "响应事件过大" }
        }
    }
    event()
    publishThink(true)
    check(finished && answer.isNotBlank()) { "回复未完成，请重试" }
    return answer.toString().also { if (answer.length != published) onPartial(it) }
}

/** Reasoning text attached to a non-streamed reply, if the provider sends any. */
private fun reasoningOf(root: JsonObject, message: JsonObject?, anthropic: Boolean): String? = if (anthropic) {
    (root["content"] as? JsonArray).orEmpty()
        .mapNotNull { block ->
            val obj = block as? JsonObject ?: return@mapNotNull null
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "thinking") null
            else obj["thinking"]?.jsonPrimitive?.contentOrNull
        }.joinToString("").takeIf { it.isNotBlank() }
} else listOf("reasoning_content", "reasoning")
    .firstNotNullOfOrNull { message?.get(it)?.jsonPrimitive?.contentOrNull }