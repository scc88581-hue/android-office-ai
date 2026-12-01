package com.tools123.epubreader.net

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentToolStreamTest {
    private fun response(text: String) = Response.Builder().request(Request.Builder().url("https://example.com").build())
        .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(text.toResponseBody()).build()

    @Test(expected = IllegalStateException::class)
    fun truncatedToolStreamIsNotExecuted() {
        response("data: {}\n\n").use { readSse(it) { false } }
    }

    @Test fun completedStreamIsAccepted() {
        var events = 0
        response("data: {}\n\ndata: [DONE]\n\n").use { readSse(it) { events++; false } }
        assertEquals(1, events)
    }

    @Test(expected = IllegalStateException::class)
    fun serverErrorsAreNotIgnored() {
        response("data: {\"error\":\"failed\"}\n\n").use { readSse(it) { true } }
    }
}
