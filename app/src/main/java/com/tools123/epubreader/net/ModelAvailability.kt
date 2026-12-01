package com.tools123.epubreader.net

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest

internal class ModelAvailability(context: Context, config: OnlineAiConfig, capability: AiCapability) {
    private val prefs = context.getSharedPreferences("model_probe_v1", Context.MODE_PRIVATE)
    private val prefix = MessageDigest.getInstance("SHA-256").digest(
        listOf(config.provider, config.endpoint, config.apiKey, capability.name).joinToString("\u0000").toByteArray()
    ).joinToString("") { "%02x".format(it) }

    fun read(model: String): String? {
        val saved = prefs.getString(prefix + model, null)?.split('|', limit = 2) ?: return null
        val timestamp = saved.first().toLongOrNull() ?: return null
        return saved.getOrNull(1)?.takeIf { System.currentTimeMillis() - timestamp in 0..900_000L }
    }

    fun write(model: String, result: String) {
        prefs.edit().putString(prefix + model, "${System.currentTimeMillis()}|$result").apply()
    }
}

internal fun modelCandidate(model: String, capability: AiCapability): Boolean {
    val id = model.lowercase().substringAfterLast('/')
    if (capability == AiCapability.IMAGE_EDIT) return id.startsWith("gpt-image") || id.contains("image-edit") ||
        id.startsWith("qwen-image-2.") || id.startsWith("qwen-image-3.") || id == "dall-e-2" || id == "chatgpt-image-latest"
    if (capability == AiCapability.SPEECH) return ("tts" in id || "speech" in id) && "realtime" !in id
    if (listOf("embedding", "rerank", "speech", "audio", "tts", "asr", "realtime", "livetranslate", "s2s", "image", "video", "whisper", "dall-e").any { it in id }) return false
    if (capability == AiCapability.OCR) return listOf("ocr", "vision", "-vl", "omni", "gpt-4o", "gpt-4.1", "gpt-5", "gemini", "claude", "qwen3.5", "qwen3.6", "qwen3.7", "qwen3.8").any { it in id }
    return "ocr" !in id && (capability == AiCapability.TRANSLATION || "-mt-" !in id)
}

internal suspend fun probeModel(client: OnlineAiClient, config: OnlineAiConfig, capability: AiCapability, model: String): String {
    return try {
        withTimeoutOrNull(if (capability == AiCapability.IMAGE_EDIT) 240_000L else 15_000L) {
            AiCapabilityProbe.check(client, config.copy(capabilityModels = mapOf(capability to model)), capability)
            "ok"
        } ?: "retry"
    } catch (e: CancellationException) { throw e }
    catch (e: ModelHttpFailure) {
        when {
            e.quota -> "quota"
            e.status in listOf(401, 403) -> "access"
            e.status in listOf(400, 404, 422) -> "unsupported"
            else -> "retry"
        }
    } catch (e: CapabilityMismatch) { "mismatch" }
    catch (e: Exception) { "retry" }
}
