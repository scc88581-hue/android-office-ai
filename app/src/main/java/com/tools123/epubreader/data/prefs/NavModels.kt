package com.tools123.epubreader.data.prefs

import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class NavSection {
    FAVORITES,
    NEWS,
    BOOKS,
    EBOOKS,
    SOCIAL,
}

@Serializable
data class NavSite(
    val id: String,
    val name: String,
    val url: String,
    val section: NavSection = NavSection.BOOKS,
)

@Serializable
data class NavChanges(
    val added: List<NavSite> = emptyList(),
    val removed: List<String> = emptyList(),
) {
    val untouched: Boolean get() = added.isEmpty() && removed.isEmpty()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(stored: String?): NavChanges =
            runCatching { json.decodeFromString<NavChanges>(stored.orEmpty()) }.getOrDefault(NavChanges())

        fun encode(changes: NavChanges): String = json.encodeToString(changes)
    }
}

@Serializable
data class RecentSite(
    val host: String,
    val url: String,
)

@Serializable
data class NavRecents(val sites: List<RecentSite> = emptyList()) {

    fun used(url: String): NavRecents {
        val site = frontPage(url) ?: return this
        val rest = sites.filterNot { it.host == site.host }
        return NavRecents((listOf(site) + rest).take(LIMIT))
    }

    fun cleared(url: String): NavRecents {
        val host = frontPage(url)?.host ?: return this
        return NavRecents(sites.filterNot { it.host == host })
    }

    val empty: Boolean get() = sites.isEmpty()

    companion object {
        const val LIMIT = 8

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(stored: String?): NavRecents =
            runCatching { json.decodeFromString<NavRecents>(stored.orEmpty()) }.getOrDefault(NavRecents())

        fun encode(recents: NavRecents): String = json.encodeToString(recents)
    }
}

private fun frontPage(url: String): RecentSite? = runCatching {
    val uri = URI(url)
    val host = uri.host?.lowercase() ?: return null
    val scheme = if (uri.scheme == "http") "http" else "https"
    val port = if (uri.port > 0) ":${uri.port}" else ""
    RecentSite(host = host, url = "$scheme://$host$port/")
}.getOrNull()

interface NavStore {
    val browserSitePreferences: Flow<BrowserSitePreferences> get() = kotlinx.coroutines.flow.flowOf(BrowserSitePreferences())
    suspend fun setBrowserSitePreferences(value: BrowserSitePreferences) {}
    val browserTranslateOn: Flow<Boolean> get() = kotlinx.coroutines.flow.flowOf(true)
    suspend fun setBrowserTranslateOn(value: Boolean) {}
    val browserDisplayMode: Flow<String> get() = kotlinx.coroutines.flow.flowOf("translation")
    suspend fun setBrowserDisplayMode(value: String) {}
    val navChanges: Flow<NavChanges>

    suspend fun updateNavChanges(transform: (NavChanges) -> NavChanges)

    val navRecents: Flow<NavRecents>

    suspend fun setNavRecents(value: NavRecents)
}
