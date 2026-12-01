package com.tools123.epubreader.net

import com.tools123.epubreader.data.offline.ChatMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class OnlineAiModelsTest {
    @Test fun individualWebToolsOnlyReachSupportedRoutes() = runBlocking {
        val config = OnlineAiConfig("https://api.deepseek.com/v1","deepseek-flash", enabled = true)
        val tools = mutableListOf<String?>()
        val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            tools += Json.parseToJsonElement(buffer.readUtf8()).jsonObject["tools"]?.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"choices":[{"message":{"content":"OK"}}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build())
        val turns = listOf(ChatMessage("user","test"))
        client.chat(config, turns)
        client.chatWithTools(config, turns, null, true, false, null)
        client.chatWithTools(config, turns, null, false, true, null)
        assertEquals(listOf(null, """[{"type":"deepseek_web_search"}]""", """[{"type":"deepseek_read_url"}]"""), tools)
        assertFalse(config.copy(model="other").supportsWebTools())
        assertFalse(config.copy(endpoint="https://other.example/v1").supportsWebTools())
        assertFalse(config.copy(enabled=false).supportsWebTools())
    }

    @Test fun bailianSearchCanBeProbedWithoutAssumingModelSupport() {
        val config = OnlineAiConfig("https://dashscope.aliyuncs.com/compatible-mode/v1", "kimi-k3", enabled = true)
        assertTrue(config.canProbeWebSearch())
        assertFalse(config.supportsWebTools())
        assertFalse(config.copy(enabled = false).canProbeWebSearch())
        assertFalse(config.copy(endpoint = "https://example.com/v1").canProbeWebSearch())
    }

    @Test fun olderSettingsKeepTheirModelForEveryCapability() {
        val config = Json.decodeFromString<OnlineAiConfig>("""{"endpoint":"https://example.com/v1","model":"old-model"}""")
        AiCapability.entries.forEach { assertEquals("old-model", config.forCapability(it).model) }
    }
    @Test fun independentModelsSurviveSerializationAndReachRequests() = runBlocking {
        val original = OnlineAiConfig("https://example.com/v1", "fallback", capabilities = AiCapability.entries.toSet(),
            capabilityModels = mapOf(AiCapability.CHAT to "chat-model", AiCapability.TRANSLATION to "translator", AiCapability.OCR to "vision", AiCapability.FILES to "reader"))
        val config = Json.decodeFromString<OnlineAiConfig>(Json.encodeToString(original))
        val seen = mutableListOf<String>()
        val client = OnlineAiClient(OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer(); chain.request().body!!.writeTo(buffer)
            seen += Json.parseToJsonElement(buffer.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"choices":[{"message":{"content":"OK"}}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build())
        original.capabilityModels.keys.forEach { client.chat(config.forCapability(it), listOf(ChatMessage("user", "test"))) }
        assertEquals(listOf("chat-model", "translator", "vision", "reader"), seen)
        assertEquals("fallback", config.copy(capabilityModels = emptyMap()).modelFor(AiCapability.OCR))
    }
    @Test fun modelListsUseServicePrefixAndDoNotRequireADefaultModel() = runBlocking {
        for (provider in listOf("custom", "anthropic")) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals("https://example.com/compatible-mode/v1/models", chain.request().url.toString())
                assertEquals("GET", chain.request().method)
                assertEquals(if (provider == "anthropic") "test-key" else "Bearer test-key",
                    chain.request().header(if (provider == "anthropic") "x-api-key" else "Authorization"))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"data":[{"id":"vision"},{"id":"chat"},{"id":"chat"},{"id":""}]}""".toResponseBody("application/json".toMediaType())).build()
            }.build()
            val suffix = if (provider == "anthropic") "/messages" else "/chat/completions"
            assertEquals(listOf("chat", "vision"), OnlineAiModelCatalog(client).fetch(OnlineAiConfig("https://example.com/compatible-mode/v1$suffix", apiKey = "test-key", provider = provider)))
        }
    }
    @Test fun customAnthropicGatewayUsesMessagesWithoutProviderSelection() {
        val config = OnlineAiConfig("https://example.com/apps/anthropic", "test")
        assertTrue(config.prefersAnthropic())
        assertEquals("/apps/anthropic/v1/messages", config.url().encodedPath)
    }

    @Test fun catalogErrorsDoNotExposeProviderBody() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                .body("private diagnostic secret".toResponseBody()).build()
        }.build()
        try { OnlineAiModelCatalog(client).fetch(OnlineAiConfig("https://example.com/v1")); fail("Expected failure") }
        catch (e: ModelCatalogFailure) { assertEquals(401, e.status); assertFalse(e.message!!.contains("secret")) }
    }
}
