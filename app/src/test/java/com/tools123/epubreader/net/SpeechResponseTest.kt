package com.tools123.epubreader.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

class SpeechResponseTest {
    private val wav = ByteArray(128).apply {
        "RIFF".toByteArray().copyInto(this)
        "WAVE".toByteArray().copyInto(this, 8)
    }

    @Test fun sharedPlaybackDecoderAcceptsBinaryBase64HexAndDownload() = runBlocking {
        val encoded = Base64.getEncoder().encodeToString(wav)
        val hex = wav.joinToString("") { "%02x".format(it) }
        for (sample in listOf(wav, """{"audioContent":"$encoded"}""".toByteArray(),
            """{"output":{"audio":{"data":"$encoded"}}}""".toByteArray(),
            """{"data":{"audio":"$hex"}}""".toByteArray())) {
            assertArrayEquals(wav, OnlineSpeechAudio.decode(sample) { error("unexpected download") })
        }
        val link = "https://files.example/test.wav"
        for (sample in listOf("""{"output":{"audio":{"url":"$link"}}}""", """{"data":{"audio":"$link"}}""")) {
            assertArrayEquals(wav, OnlineSpeechAudio.decode(sample.toByteArray()) { assertEquals(link, it); wav })
        }
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonAudioDownload() = runBlocking {
        OnlineSpeechAudio.decode("""{"url":"https://files.example/error"}""".toByteArray()) { "<html/>".toByteArray() }
        Unit
    }
}
