package com.tools123.epubreader.net

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import com.tools123.epubreader.data.offline.ChatMessage
import java.io.ByteArrayOutputStream

internal class CapabilityMismatch : IllegalStateException("接口可达，但未通过此能力测试，请检查模型及能力分配")

/** Exercises the selected modality; a text response alone does not establish vision support. */
object AiCapabilityProbe {
    suspend fun check(client: OnlineAiClient, config: OnlineAiConfig, capability: AiCapability) {
        if (capability == AiCapability.IMAGE_EDIT) {
            val context = com.tools123.epubreader.Tools123ReaderApp.instance
            val sample = context.resources.openRawResource(com.tools123.epubreader.R.drawable.ocr_test_sample).use { it.readBytes() }
            OnlineImageEdit.edit(config.forCapability(capability), sample, "image/png", "把背景改为浅蓝色")
            return
        }
        if (capability == AiCapability.SPEECH) {
            OnlineSpeechAudio.fetch(config.forCapability(capability), "语音测试。")
            return
        }
        val prompt = when (capability) {
            AiCapability.OCR -> "识别图片中的文字，只返回识别到的文字。"
            AiCapability.TRANSLATION -> "Translate 猫 into English. Reply with only the translated word."
            AiCapability.FILES -> "从以下测试文档提取订单编号，只返回编号：订单编号 TEST-428，数量 3。"
            AiCapability.SPEECH, AiCapability.IMAGE_EDIT -> error("Expected text capability")
            AiCapability.CHAT -> "Reply with only OK."
        }
        val expected = when (capability) {
            AiCapability.OCR -> "ABC123"
            AiCapability.TRANSLATION -> "cat"
            AiCapability.FILES -> "TEST-428"
            AiCapability.SPEECH, AiCapability.IMAGE_EDIT -> error("Expected text capability")
            AiCapability.CHAT -> "OK"
        }
        val image = if (capability == AiCapability.OCR) {
            val bitmap = Bitmap.createBitmap(480, 160, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                canvas.drawText("ABC123", 25f, 110f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 80f })
                val bytes = ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
                AiImage("image/png", Base64.encodeToString(bytes, Base64.NO_WRAP), 480, 160)
            } finally { bitmap.recycle() }
        } else null
        val answer = if (image != null) recognizeOnline(client, config.forCapability(capability), image, prompt).text else client.chat(config.forCapability(capability), listOf(ChatMessage("user", prompt)), image)
        if (!answer.trim().trim('.', '。', '！', '!', ' ').equals(expected, ignoreCase = true)) throw CapabilityMismatch()
    }
}
