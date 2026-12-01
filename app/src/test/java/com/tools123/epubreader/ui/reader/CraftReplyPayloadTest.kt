package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class CraftReplyPayloadTest {
    @Test fun successAfterLargeDataIsParsedWithoutLosingMetadata() {
        val data = StringBuilder("{\"data\":{\"base64\":\"").append("AAAA".repeat(300000))
            .append("\",\"width\":600},\"ok\":true}")
        val payload = craftReplyPayload(data)
        assertEquals(1200000, payload.end - payload.start)
        assertEquals(600, payload.metadata.getInt("width"))
        assertEquals(false, payload.metadata.has("base64"))
    }
    @Test(expected = IllegalStateException::class)
    fun errorEnvelopeIsNotAcceptedAsAFile() {
        craftReplyPayload("{\"ok\":false,\"data\":{\"base64\":\"AAAA\"},\"error\":\"failed\"}")
    }
    @Test(expected = IllegalArgumentException::class)
    fun truncatedPayloadIsRejected() { craftReplyPayload("{\"data\":{\"base64\":\"AAAA") }
}
