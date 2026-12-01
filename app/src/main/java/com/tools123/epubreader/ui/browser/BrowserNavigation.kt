package com.tools123.epubreader.ui.browser

import java.net.URI
import java.net.URLDecoder

/** App deep links must not replace a working web document with an error page. */
object BrowserNavigation {
    fun isWebUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)

    fun shouldBlock(value: String): Boolean = !isWebUrl(value) && value != "about:blank"

    fun webFallback(value: String): String? {
        if (!shouldBlock(value)) return null
        val query = runCatching { URI(value).rawQuery }.getOrNull().orEmpty()
        val candidates = query.split('&').mapNotNull { part ->
            val key = part.substringBefore('=')
            if (key !in setOf("url", "target", "fallback_url", "browser_fallback_url")) null
            else part.substringAfter('=', "")
        } + Regex("(?:#Intent;|;)S\\.browser_fallback_url=([^;]+)").find(value)?.groupValues?.get(1).orEmpty()
        return candidates.mapNotNull { encoded ->
            runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()?.takeIf(::isWebUrl)
        }.firstOrNull()
    }
}
