package com.tools123.epubreader.net

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class AiRoutesTest {
    @Test fun sameProviderCanHaveIndependentModelsAndKeys() {
        val chat = OnlineAiConfig("https://example.com/v1", "chat", "key-a", true, "custom", id = "a", capabilities = setOf(AiCapability.CHAT))
        val ocr = chat.copy(id = "b", model = "vision", apiKey = "key-b", capabilities = setOf(AiCapability.OCR))
        val profiles = AiRoutes.upsert(listOf(chat), ocr)
        assertEquals("key-a", AiRoutes.select(profiles, AiCapability.CHAT)?.apiKey)
        assertEquals("key-b", AiRoutes.select(profiles, AiCapability.OCR)?.apiKey)
        assertNull(AiRoutes.select(profiles, AiCapability.TRANSLATION))
        val restored = Json.decodeFromString<List<OnlineAiConfig>>(Json.encodeToString(profiles))
        assertEquals(profiles, restored)
    }
    @Test fun assignmentMovesOnlySelectedCapabilitiesAndDisabledDoesNotTakeOver() {
        val first = OnlineAiConfig(id = "a", enabled = true, capabilities = setOf(AiCapability.CHAT, AiCapability.FILES))
        val second = OnlineAiConfig(id = "b", enabled = true, capabilities = setOf(AiCapability.CHAT))
        val moved = AiRoutes.upsert(listOf(first), second)
        assertEquals(setOf(AiCapability.FILES), moved.first().capabilities)
        assertEquals("b", AiRoutes.select(moved, AiCapability.CHAT)?.id)
        assertEquals("a", AiRoutes.select(moved, AiCapability.FILES)?.id)
        assertEquals("a", AiRoutes.select(AiRoutes.upsert(listOf(first), second.copy(enabled = false)), AiCapability.CHAT)?.id)
    }
    @Test fun partialOrBlankTranslationCannotBeMistakenForSuccess() {
        assertEquals(mapOf("a" to "甲", "b" to "乙"), OnlineAiRouter.parseTranslationMap("""```json
{"b":"乙","a":"甲","invented":"extra"}
```""", setOf("a", "b")))
        assertThrows(IllegalStateException::class.java) { OnlineAiRouter.parseTranslationMap("""{"a":"甲"}""", setOf("a", "b")) }
        assertThrows(IllegalStateException::class.java) { OnlineAiRouter.parseTranslationMap("""{"a":" "}""", setOf("a")) }
    }
}
