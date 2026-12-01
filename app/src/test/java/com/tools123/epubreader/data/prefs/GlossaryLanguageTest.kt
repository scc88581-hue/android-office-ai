package com.tools123.epubreader.data.prefs

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.*
import org.junit.Test

class GlossaryLanguageTest {
    @Test fun legacyGlossaryBelongsToOriginalTargetLanguage() {
        val prefs = mutablePreferencesOf(SettingsKeys.TARGET_LANG to "简体中文", SettingsKeys.GLOSSARY to "Lindon = 林登")
        val config = prefs.toApiConfig()
        assertEquals("Lindon = 林登", config.glossaryFor())
        assertEquals("", config.copy(targetLanguage = "English").glossaryFor())
    }
    @Test fun languageSwitchUsesOnlyItsOwnTerms() {
        val prefs = mutablePreferencesOf(SettingsKeys.TARGET_LANG to "English",
            glossaryKey("简体中文") to "Lindon = 林登", glossaryKey("English") to "圣谷 = Sacred Valley")
        val config = prefs.toApiConfig()
        assertEquals("圣谷 = Sacred Valley", config.glossaryFor())
        assertEquals("Lindon = 林登", config.copy(targetLanguage = "简体中文").glossaryFor())
    }
}
