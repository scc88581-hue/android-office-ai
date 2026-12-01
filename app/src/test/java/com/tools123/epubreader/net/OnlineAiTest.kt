package com.tools123.epubreader.net

import com.tools123.epubreader.data.offline.ChatMessage
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class OnlineAiTest {
    @Test fun preservesServicePrefixAndAcceptsCompleteEndpoint() {
        assertEquals("https://example.com/api/v1/chat/completions", OnlineAiConfig("https://example.com/api/v1/", "model").url().toString())
        assertEquals("https://example.com/v1/chat/completions", OnlineAiConfig("https://example.com/v1/chat/completions", "model").url().toString())
        for (url in listOf("http://example.com/v1", "https://key@example.com/v1", "https://example.com/v1?key=secret")) {
            try { OnlineAiConfig(url, "model").url(); fail(url) } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun sendsExplicitMessagesAndRejectsTruncatedEdits() = runBlocking {
        var truncate = false
        val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("Bearer test-key", request.header("Authorization"))
            val buffer = Buffer(); request.body!!.writeTo(buffer)
            assertTrue(buffer.readUtf8().contains("chosen document"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"choices":[{"finish_reason":"${if (truncate) "length" else "stop"}","message":{"content":"summary"}}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build())
        val config = OnlineAiConfig("https://example.com/v1", "model", "test-key", true)
        val messages = listOf(ChatMessage("user", "chosen document"))
        assertEquals("summary", client.chat(config, messages))
        truncate = true
        try { client.chat(config, messages); fail("truncated response accepted") }
        catch (e: IllegalStateException) { assertTrue(e.message!!.contains("截断")) }
    }

    @Test fun providerEndpointsPreservePrefixesAndStripTrailingSlash() {
        for (provider in OnlineAiProviders.all.filter { it.id != "custom" }) {
            val config = OnlineAiConfig(provider.endpoint + "/", "selected-model", provider = provider.id)
            val suffix = if (provider.id == "anthropic") "/messages" else "/chat/completions"
            assertEquals(provider.endpoint + suffix, config.url().toString())
            assertEquals(config.url(), config.copy(endpoint = config.url().toString() + "/").url())
        }
    }

    @Test fun anthropicUsesSystemFieldAndOnlyTextBlocks() = runBlocking {
        var truncated = false
        val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("https://api.anthropic.com/v1/messages", request.url.toString())
            assertEquals("secret", request.header("x-api-key"))
            assertEquals("2023-06-01", request.header("anthropic-version"))
            assertNull(request.header("Authorization"))
            val buffer = Buffer(); request.body!!.writeTo(buffer)
            val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            assertEquals("instruction", body["system"]!!.jsonPrimitive.content)
            assertEquals(4096, body["max_tokens"]!!.jsonPrimitive.int)
            assertEquals(1, body["messages"]!!.jsonArray.size)
            assertEquals("user", body["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"stop_reason":"${if (truncated) "max_tokens" else "end_turn"}","content":[{"type":"thinking","thinking":"hidden"},{"type":"text","text":"回答"},{"type":"text","text":"后续"}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build())
        val config = OnlineAiConfig("https://api.anthropic.com/v1", "selected-model", "secret", true, "anthropic")
        val messages = listOf(ChatMessage("system", "instruction"), ChatMessage("user", "question"))
        assertEquals("回答\n后续", client.chat(config, messages))
        truncated = true
        try { client.chat(config, messages); fail("truncated response accepted") }
        catch (e: IllegalStateException) { assertTrue(e.message!!.contains("截断")) }
    }

    @Test fun httpFailureDoesNotExposeProviderResponseOrKey() = runBlocking {
        val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                .body("secret diagnostic".toResponseBody("text/plain".toMediaType())).build()
        }.build())
        try { client.chat(OnlineAiConfig("https://example.com", "model", "secret"), listOf(ChatMessage("user", "test"))); fail("401 accepted") }
        catch (e: ModelHttpFailure) {
            assertTrue(e.message!!.contains("401"))
            assertFalse(e.message!!.contains("secret"))
        }
    }

    @Test fun visionPayloadsUseTheSelectedProtocol() = runBlocking {
        for (provider in listOf("custom", "anthropic", "gemini")) {
            val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val buffer = Buffer(); request.body!!.writeTo(buffer)
                val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
                val content = body["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonArray
                assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
                val image = content[1].jsonObject
                if (provider == "anthropic") {
                    assertEquals("base64", image["source"]!!.jsonObject["type"]!!.jsonPrimitive.content)
                    assertEquals("aGVsbG8=", image["source"]!!.jsonObject["data"]!!.jsonPrimitive.content)
                } else assertEquals("data:image/png;base64,aGVsbG8=", image["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
                val reply = if (provider == "anthropic") """{"content":[{"type":"text","text":"TEXT"}]}"""
                    else """{"choices":[{"message":{"content":"TEXT"},"finish_reason":"stop"}]}"""
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(reply.toResponseBody("application/json".toMediaType())).build()
            }.build())
            assertEquals("TEXT", client.chat(OnlineAiConfig("https://example.com/v1", "vision", provider = provider),
                listOf(ChatMessage("user", "Read this")), AiImage("image/png", "aGVsbG8=")))
        }
    }
}
