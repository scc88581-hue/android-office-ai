package com.tools123.epubreader.data.prefs

import org.junit.Assert.*
import org.junit.Test

class BrowserSitePreferencesTest {
    @Test fun site_language_persists_without_mutating_global_or_other_sites() {
        val global = ApiConfig(targetLanguage = "简体中文", glossary = "词表")
        val settings = BrowserSitePreferences().with("https://Example.org/book/1",
            SiteTranslationPreference("日语", SiteTranslationMode.ALWAYS))
        val restored = BrowserSitePreferences.decode(BrowserSitePreferences.encode(settings))
        assertEquals("日语", restored.config("https://example.org/book/2", global).targetLanguage)
        assertEquals("", restored.config("https://example.org/", global).glossary)
        assertEquals(global, restored.config("https://different.org/", global))
        assertEquals("简体中文", global.targetLanguage)
        assertEquals(SiteTranslationMode.ALWAYS, restored.forUrl("http://example.org/").mode)
        assertEquals(SiteTranslationMode.DEFAULT, restored.forUrl("https://other.example.org/").mode)
    }
    @Test fun never_and_reset_are_independent_of_language() {
        val settings = BrowserSitePreferences().with("https://example.org/", SiteTranslationPreference(mode = SiteTranslationMode.NEVER))
        assertEquals(SiteTranslationMode.NEVER, BrowserSitePreferences.decode(BrowserSitePreferences.encode(settings)).forUrl("https://example.org/page").mode)
        assertEquals(ApiConfig(), settings.config("https://example.org/", ApiConfig()))
    }
}
