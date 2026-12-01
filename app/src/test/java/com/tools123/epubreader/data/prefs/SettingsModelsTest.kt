package com.tools123.epubreader.data.prefs

import androidx.datastore.preferences.core.preferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsModelsTest {
    @Test fun retiredSpeechPreferencesUseSystem() {
        for (old in listOf("QWEN", "KOKORO", "SUPERTONIC")) {
            val saved = preferencesOf(SettingsKeys.SPEECH_ENGINE to old)
            assertEquals(SpeechEngine.SYSTEM, saved.toSpeechSettings().engine)
        }
    }

    @Test
    fun defaults_are_sane() {
        val style = ReadingStyle()
        assertEquals(18, style.fontSizeSp)
        assertEquals(ReaderTheme.PAPER, style.theme)
        assertEquals("简体中文", ApiConfig().targetLanguage)
        assertTrue(ApiConfig().offlineTranslation)
    }

    @Test
    fun a_reader_is_never_charged_twice_without_saying_so() {
        val defaults = ApiConfig()
        assertTrue(defaults.reuseTranslations)
        assertTrue(defaults.prefetchNext)
        val chosen = ApiConfig(reuseTranslations = false, prefetchNext = false).normalized()
        assertFalse(chosen.reuseTranslations)
        assertFalse(chosen.prefetchNext)
    }

    @Test
    fun the_glossary_is_one_plain_list_a_reader_can_write_by_hand() {
        val saved = ApiConfig(glossary = "  Vaelin = 维林\nAldermarch = 奥德马奇  ").normalized()
        assertEquals("Vaelin = 维林\nAldermarch = 奥德马奇", saved.glossary)
    }

    @Test
    fun normalized_trims_the_language_and_leaves_flags_untouched() {
        val normalized = ApiConfig(
            targetLanguage = " English ",
            includeContext = false,
            autoTranslateOnOpen = true,
        ).normalized()

        assertEquals("English", normalized.targetLanguage)
        assertFalse(normalized.includeContext)
        assertTrue(normalized.autoTranslateOnOpen)
    }

    @Test
    fun normalized_replaces_blank_target_language() {
        assertEquals("简体中文", ApiConfig(targetLanguage = "").normalized().targetLanguage)
        assertEquals("简体中文", ApiConfig(targetLanguage = "   ").normalized().targetLanguage)
    }

    @Test
    fun to_api_config_reads_the_language_and_context_the_app_saved() {
        val prefs = preferencesOf(
            SettingsKeys.TARGET_LANG to "English",
            SettingsKeys.INCLUDE_CONTEXT to false,
            SettingsKeys.AUTO_TRANSLATE to true,
            SettingsKeys.BASE_URL to "https://api.openai.com/v1",
            SettingsKeys.MODEL to "gpt-4o-mini",
        )

        val config = prefs.toApiConfig()

        assertEquals("English", config.targetLanguage)
        assertFalse(config.includeContext)
        assertTrue(config.autoTranslateOnOpen)
        assertTrue(config.offlineTranslation)
    }

    @Test
    fun speech_settings_stay_inside_the_rates_an_engine_understands() {
        assertEquals(SpeechSettings.RATE_MAX, SpeechSettings(rate = 9f).normalized().rate, 0f)
        assertEquals(SpeechSettings.RATE_MIN, SpeechSettings(rate = 0.1f).normalized().rate, 0f)
        assertEquals(1.4f, SpeechSettings(rate = 1.4f).normalized().rate, 0f)
    }

    @Test
    fun speech_settings_read_the_engine_and_the_rate_the_app_saved() {
        val retiredApi = preferencesOf(
            SettingsKeys.SPEECH_ENGINE to "API",
            SettingsKeys.SPEECH_RATE to 1.5f,
        ).toSpeechSettings()

        assertEquals(SpeechEngine.SYSTEM, retiredApi.engine)
        assertEquals(1.5f, retiredApi.rate, 0f)

        val defaults = preferencesOf().toSpeechSettings()
        assertEquals(SpeechEngine.AUTO, defaults.engine)
        assertEquals(1f, defaults.rate, 0f)

        val unknown = preferencesOf(SettingsKeys.SPEECH_ENGINE to "no-such-engine").toSpeechSettings()
        assertEquals(SpeechEngine.AUTO, unknown.engine)

        val outOfRange = preferencesOf(SettingsKeys.SPEECH_RATE to 7f).toSpeechSettings()
        assertEquals(SpeechSettings.RATE_MAX, outOfRange.rate, 0f)
    }

    @Test
    fun to_api_config_uses_on_device_defaults() {
        val defaults = preferencesOf().toApiConfig()

        assertEquals("简体中文", defaults.targetLanguage)
        assertTrue(defaults.includeContext)
        assertTrue(defaults.autoTranslateOnOpen)
        assertTrue(defaults.offlineTranslation)
    }

    @Test
    fun the_settings_draft_keeps_the_language_and_glossary() {
        val saved = ApiConfig(targetLanguage = "English", glossary = "Neln = 尼尔恩")
        val draft = ApiDraft.of(saved)

        assertEquals("English", draft.targetLanguage)
        assertEquals("Neln = 尼尔恩", draft.glossary)
        assertEquals(saved.copy(glossaries = mapOf("English" to "Neln = 尼尔恩")), draft.toConfig(saved))
    }

    @Test
    fun speech_volume_is_clamped_to_the_allowed_range() {
        val outOfRange = PlaybackSettings(speechVolume = -2f).normalized()

        assertEquals(0f, outOfRange.speechVolume, 0.001f)
    }
}
