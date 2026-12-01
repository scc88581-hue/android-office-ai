package com.tools123.epubreader.net

import org.junit.Assert.*
import org.junit.Test

class ProviderAdapterTest {
    @Test fun sameGatewayUsesDifferentProtocolsPerOperation() {
        val cfg = OnlineAiConfig("https://example.cn-beijing.maas.aliyuncs.com/apps/anthropic", "qwen-vl-ocr")
        val adapter = ProviderAdapter(cfg)
        assertTrue(adapter.anthropic)
        assertEquals("/apps/anthropic/v1/messages", adapter.chatUrl().encodedPath)
        assertEquals("/compatible-mode/v1/models", adapter.catalogUrl.encodedPath)
        assertEquals(ApiAuth.BEARER, adapter.catalogAuth)
        assertTrue(adapter.structuredOcr)
        assertEquals(adapter.multimodalUrl, ProviderAdapter(cfg.copy(model = "qwen3-tts-flash")).speechUrl)
    }
    @Test fun customHostKeepsItsOwnPrefix() {
        val adapter = ProviderAdapter(OnlineAiConfig("https://example.com/tenant/v1", "qwen-vl-ocr"))
        assertFalse(adapter.structuredOcr)
        assertEquals("/tenant/v1/models", adapter.catalogUrl.encodedPath)
        assertEquals("/tenant/v1/chat/completions", adapter.chatUrl().encodedPath)
        assertEquals("/tenant/v1/audio/speech", adapter.speechUrl.encodedPath)
    }
    @Test fun speechProvidersUseTheirNativeEndpoints() {
        assertEquals("/v1/t2a_v2", ProviderAdapter(OnlineAiConfig("https://api.minimax.io/v1")).speechUrl.encodedPath)
        assertEquals("/v1/text:synthesize", ProviderAdapter(OnlineAiConfig("https://texttospeech.googleapis.com")).speechUrl.encodedPath)
    }
}
