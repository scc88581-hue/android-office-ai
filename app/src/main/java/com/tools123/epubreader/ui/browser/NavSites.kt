package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.NavChanges
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.data.prefs.NavSite
import com.tools123.epubreader.data.prefs.RecentSite
import java.net.URI

private const val DEFAULT_ICON_PATH = "/favicon.ico"

object NavCatalog {

    val SECTIONS: List<NavSection> = listOf(NavSection.FAVORITES, NavSection.EBOOKS, NavSection.NEWS, NavSection.BOOKS, NavSection.SOCIAL)

    val BUILT_IN: List<BuiltInSite> = listOf(
        BuiltInSite("bbc", R.string.nav_global_bbc, "https://www.bbc.com/news", NavSection.NEWS, null),
        BuiltInSite("cnn", R.string.nav_global_cnn, "https://edition.cnn.com/", NavSection.NEWS, null),
        BuiltInSite("hackernews", R.string.nav_global_hackernews, "https://news.ycombinator.com/", NavSection.NEWS, null),
        BuiltInSite("medium", R.string.nav_global_medium, "https://medium.com/", NavSection.NEWS, null),
        BuiltInSite("wikipedia", R.string.nav_global_wikipedia, "https://en.wikipedia.org/", NavSection.BOOKS, null),
        BuiltInSite("goodreads", R.string.nav_global_goodreads, "https://www.goodreads.com/", NavSection.BOOKS, null),
        BuiltInSite("arxiv", R.string.nav_global_arxiv, "https://arxiv.org/", NavSection.BOOKS, null),
        BuiltInSite("archive", R.string.nav_global_archive, "https://archive.org/", NavSection.EBOOKS, null),
        BuiltInSite("google_books", R.string.nav_global_google_books, "https://books.google.com/", NavSection.EBOOKS, null),
        BuiltInSite("gutenberg", R.string.nav_global_gutenberg, "https://www.gutenberg.org/", NavSection.EBOOKS, null),
        BuiltInSite("openlibrary", R.string.nav_global_openlibrary, "https://openlibrary.org/", NavSection.EBOOKS, null),
        BuiltInSite("wikisource", R.string.nav_global_wikisource, "https://wikisource.org/", NavSection.EBOOKS, null),
        BuiltInSite("manybooks", R.string.nav_global_manybooks, "https://manybooks.net/", NavSection.EBOOKS, null),
        BuiltInSite("standardebooks", R.string.nav_global_standardebooks, "https://standardebooks.org/", NavSection.EBOOKS, null),
        BuiltInSite("ctext", R.string.nav_global_ctext, "https://ctext.org/zhs", NavSection.BOOKS, null),
        BuiltInSite("facebook", R.string.nav_global_facebook, "https://www.facebook.com/", NavSection.SOCIAL, null),
        BuiltInSite("reddit", R.string.nav_global_reddit, "https://www.reddit.com/", NavSection.SOCIAL, null),
        BuiltInSite("youtube", R.string.nav_global_youtube, "https://www.youtube.com/", NavSection.SOCIAL, null),
        BuiltInSite("x", R.string.nav_global_x, "https://x.com/", NavSection.SOCIAL, null),
    )

    fun items(changes: NavChanges): List<NavItem> {
        val kept = BUILT_IN.filter { it.id !in changes.removed }.map { site ->
            NavItem(
                id = site.id,
                url = site.url,
                section = site.section,
                nameRes = site.nameRes,
                name = "",
                builtin = true,
                iconPath = site.iconPath,
            )
        }
        val added = changes.added.map { site ->
            NavItem(
                id = site.id,
                url = site.url,
                section = site.section,
                nameRes = 0,
                name = site.name,
                builtin = false,
                iconPath = DEFAULT_ICON_PATH,
            )
        }
        return kept + added
    }

    fun recentItem(site: RecentSite): NavItem = NavItem(
        id = site.host,
        url = site.url,
        section = NavSection.NEWS,
        nameRes = 0,
        name = site.host,
        builtin = false,
        iconPath = DEFAULT_ICON_PATH,
    )

    fun customSite(name: String, address: String, section: NavSection, taken: Set<String>): NavSite? {
        val url = BrowserSites.addressOf(address) ?: return null
        val host = BrowserSites.hostOf(url).lowercase()
        if (host.isBlank() || (section != NavSection.FAVORITES && host in taken)) return null
        val clean = name.trim()
        return NavSite(
            id = if (section == NavSection.FAVORITES) "bookmark:$url" else host,
            name = clean.ifBlank { host },
            url = url,
            section = section,
        )
    }

    fun markUrl(item: NavItem): String? = runCatching {
        val path = item.iconPath ?: return null
        val uri = URI(item.url)
        val host = uri.host ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val scheme = uri.scheme ?: "https"
        "$scheme://$host$port$path"
    }.getOrNull()
}

data class BuiltInSite(
    val id: String,
    val nameRes: Int,
    val url: String,
    val section: NavSection,
    val iconPath: String? = DEFAULT_ICON_PATH,
)

data class NavItem(
    val id: String,
    val url: String,
    val section: NavSection,
    val nameRes: Int,
    val name: String,
    val builtin: Boolean,
    val iconPath: String?,
)
