package com.tools123.epubreader.ui.browser

import java.net.URLEncoder

object BrowserSites {

    const val HOME_URL = "https://www.google.com/"
    const val SEARCH_URL = "https://www.google.com/search?q="

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://\\S*$")

    private val HOST = Regex("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(:\\d{1,5})?(/[\\w./?=%&~#+-]*)?$")

    private val LOCAL =
        Regex("(localhost|127\\.0\\.0\\.1|\\[::1\\]|192\\.168\\.\\d{1,3}\\.\\d{1,3})(:\\d{1,5})?(/[\\w./?=%&~#+-]*)?$")

    fun addressOf(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty()) return null
        if (SCHEME.matches(raw)) return raw
        if (LOCAL.matches(raw)) return "http://$raw"
        if (HOST.matches(raw)) return "https://$raw"
        return null
    }

    fun resolve(input: String): String? {
        val words = input.trim()
        if (words.isEmpty()) return null
        return addressOf(words) ?: search(words)
    }

    fun search(words: String): String = SEARCH_URL + URLEncoder.encode(words.trim(), "UTF-8")

    fun hostOf(url: String): String = runCatching {
        val uri = java.net.URI(url)
        uri.host ?: url
    }.getOrDefault(url)
}
