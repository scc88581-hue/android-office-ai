package com.tools123.epubreader.data.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the online player cuts a page into requests: no text lost, no broken surrogate pair. */
class OnlineSpeechChunksTest {
    @Test fun onlineSpeechPrefersACompleteSentenceOverALaterSpace() {
        val sentence = "a".repeat(300) + "."
        val rest = "word ".repeat(80).trimEnd()
        assertEquals(listOf(sentence, rest), speechChunks("$sentence $rest").toList())
    }

    @Test fun onlineSpeechHardLimitPreservesSurrogatePairsAndSkipsBlankInput() {
        val input = "a".repeat(479) + "🌱" + "b".repeat(490)
        val clips = speechChunks(input).toList()
        assertEquals(input, clips.joinToString(""))
        assertTrue(clips.all { it.length <= 480 && !it.first().isLowSurrogate() && !it.last().isHighSurrogate() })
        assertTrue(speechChunks("  \n ").none())
    }

    @Test fun chunksKeepAllTextAndSupplementaryCharacters() {
        val input = "你好𠀀世界！继续读，不能漏字。"
        assertEquals(input, speechChunks(input).joinToString(""))
        assertFalse(speechChunks(input).any { it.isBlank() })
    }
}
