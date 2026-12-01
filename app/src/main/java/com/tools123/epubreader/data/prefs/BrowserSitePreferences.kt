package com.tools123.epubreader.data.prefs

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class SiteTranslationMode { DEFAULT, ALWAYS, NEVER }

@Serializable
data class SiteTranslationPreference(
    val targetLanguage: String? = null,
    val mode: SiteTranslationMode = SiteTranslationMode.DEFAULT,
)

@Serializable
data class BrowserSitePreferences(val sites: Map<String, SiteTranslationPreference> = emptyMap()) {
    fun forUrl(url: String) = sites[host(url)] ?: SiteTranslationPreference()
    fun with(url: String, preference: SiteTranslationPreference): BrowserSitePreferences {
        val key = host(url).takeIf { it.isNotBlank() } ?: return this
        return copy(sites = sites + (key to preference))
    }
    fun config(url: String, global: ApiConfig): ApiConfig {
        val target = forUrl(url).targetLanguage ?: return global
        return global.copy(targetLanguage = target, glossary = if (target == global.targetLanguage) global.glossary else "")
    }
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun host(url: String): String = runCatching { java.net.URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        fun decode(value: String?) = runCatching { json.decodeFromString<BrowserSitePreferences>(value.orEmpty()) }.getOrDefault(BrowserSitePreferences())
        fun encode(value: BrowserSitePreferences) = json.encodeToString(value)
    }
}
