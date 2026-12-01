package com.tools123.epubreader.data.speech

import com.tools123.epubreader.core.Txt

interface SpeechPlayer {

    suspend fun prepare(languageTag: String): Txt?

    suspend fun speak(text: String): Txt?

    suspend fun speakSequence(texts: List<String>, onStart: (Int) -> Unit): Txt? {
        for ((index, text) in texts.withIndex()) {
            onStart(index)
            speak(text)?.let { return it }
        }
        return null
    }

    fun stop()

    fun release()
}
