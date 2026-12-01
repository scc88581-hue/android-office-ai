package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.data.prefs.NavChanges
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.data.prefs.NavSite
import com.tools123.epubreader.data.prefs.RecentSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavSitesTest {

    @Test
    fun ebooks_precede_news_and_archive_is_not_duplicated() {
        assertTrue(NavCatalog.SECTIONS.indexOf(NavSection.EBOOKS) < NavCatalog.SECTIONS.indexOf(NavSection.NEWS))
        val items = NavCatalog.items(NavChanges())
        assertEquals(listOf("archive", "google_books", "gutenberg", "openlibrary", "wikisource", "manybooks", "standardebooks"),
            items.filter { it.section == NavSection.EBOOKS }.map { it.id })
        assertEquals(1, items.count { it.url == "https://archive.org/" })
        assertEquals("https://wikisource.org/", items.first { it.id == "wikisource" }.url)
        assertTrue(NavCatalog.items(NavChanges(removed = listOf("archive"))).none { it.id == "archive" })
    }

    @Test
    fun ebook_customizations_survive_reload_and_keep_other_groups() {
        val changes = NavChanges(
            added = listOf(NavSite("reader.example.org", "Reader", "https://reader.example.org/", NavSection.EBOOKS)),
            removed = listOf("google_books", "bbc"),
        )
        val restored = NavChanges.decode(NavChanges.encode(changes))
        assertEquals(changes, restored)
        val items = NavCatalog.items(restored)
        assertTrue(items.none { it.id == "google_books" || it.id == "bbc" })
        assertEquals(NavSection.EBOOKS, items.first { it.id == "reader.example.org" }.section)
        assertTrue(items.any { it.id == "wikisource" && it.section == NavSection.EBOOKS })
        assertTrue(items.any { it.id == "wikipedia" && it.section == NavSection.BOOKS })
    }

    @Test
    fun favorites_precede_ebooks_and_curated_groups_offer_sites() {
        assertEquals(NavSection.entries.size, NavCatalog.SECTIONS.size)
        assertTrue(NavCatalog.SECTIONS.indexOf(NavSection.FAVORITES) < NavCatalog.SECTIONS.indexOf(NavSection.EBOOKS))
        NavCatalog.SECTIONS.filterNot { it == NavSection.FAVORITES }.forEach { section ->
            val offered = NavCatalog.BUILT_IN.count { it.section == section }
            assertTrue("the $section group has too little in it: $offered", offered >= 4)
        }
    }

    @Test
    fun every_site_is_a_page_that_opens_and_is_called_by_its_own_name() {
        assertTrue(NavCatalog.BUILT_IN.all { it.url.startsWith("https://") })
        assertTrue(NavCatalog.BUILT_IN.all { it.nameRes != 0 })
        assertEquals(NavCatalog.BUILT_IN.map { it.id }.distinct().size, NavCatalog.BUILT_IN.size)
        assertEquals(NavCatalog.BUILT_IN.map { it.nameRes }.distinct().size, NavCatalog.BUILT_IN.size)
        assertEquals(NavCatalog.BUILT_IN.map { it.url }.distinct().size, NavCatalog.BUILT_IN.size)
    }

    @Test
    fun every_way_a_book_is_read_has_its_place_in_the_books_group() {
        val urls = NavCatalog.BUILT_IN.filter { it.section == NavSection.BOOKS }.map { it.url }
        listOf(
            "en.wikipedia.org",
            "ctext.org",
            "goodreads.com",
            "arxiv.org",
        ).forEach { host ->
            assertTrue("no book site for $host", urls.any { it.contains(host) })
        }
    }

    @Test
    fun every_group_lists_pages_the_reader_can_reach() {
        val hosts = NavCatalog.BUILT_IN
            .filter { it.section == NavSection.SOCIAL }
            .map { BrowserSites.hostOf(it.url) }
        assertEquals(
            listOf(
                "www.facebook.com",
                "www.reddit.com",
                "www.youtube.com",
                "x.com",
            ),
            hosts,
        )
    }

    @Test
    fun a_site_used_lately_is_a_tile_called_by_its_host() {
        val tile = NavCatalog.recentItem(RecentSite("reading.example.org", "https://reading.example.org/"))
        assertEquals("reading.example.org", tile.name)
        assertEquals(0, tile.nameRes)
        assertFalse(tile.builtin)
        assertEquals("https://reading.example.org/favicon.ico", NavCatalog.markUrl(tile))
    }

    @Test
    fun a_site_shows_its_own_mark_and_is_asked_for_it_at_its_own_address() {
        val douban = NavCatalog.items(NavChanges()).first { it.url == "https://en.wikipedia.org/" }
        assertNull(NavCatalog.markUrl(douban))

        val local = NavItem(
            id = "local",
            url = "http://192.168.1.10:8000/books",
            section = NavSection.BOOKS,
            nameRes = 0,
            name = "局域网书库",
            builtin = false,
            iconPath = "/favicon.ico",
        )
        assertEquals("http://192.168.1.10:8000/favicon.ico", NavCatalog.markUrl(local))

        val bare = local.copy(iconPath = null)
        assertNull(NavCatalog.markUrl(bare))
        val notAPage = local.copy(url = "not a url")
        assertNull(NavCatalog.markUrl(notAPage))
    }

    @Test
    fun every_built_in_mark_is_an_address_on_the_site_itself_or_left_out() {
        NavCatalog.BUILT_IN.forEach { site ->
            val path = site.iconPath
            if (path != null) {
                assertTrue("$path is not a path on ${site.url}", path.startsWith("/"))
                val item = NavCatalog.items(NavChanges()).first { it.id == site.id }
                val mark = NavCatalog.markUrl(item)!!
                val host = java.net.URI(site.url).host
                assertTrue("the mark of ${site.id} is not asked for from the site: $mark", mark.contains(host))
            }
        }
        assertTrue(NavCatalog.BUILT_IN.any { it.iconPath == null })
        assertTrue(NavCatalog.BUILT_IN.all { it.iconPath == null })
    }

    @Test
    fun the_page_holds_the_sites_it_ships_with_until_the_reader_changes_it() {
        val items = NavCatalog.items(NavChanges())
        assertEquals(NavCatalog.BUILT_IN.size, items.size)
        assertTrue(items.all { it.builtin })
        assertTrue(items.all { it.nameRes != 0 })
    }

    @Test
    fun a_site_taken_off_leaves_the_page_and_one_added_appears_in_its_group() {
        val changes = NavChanges(
            added = listOf(NavSite("blog.example.org", "读书博客", "https://blog.example.org", NavSection.BOOKS)),
            removed = listOf("bbc", "reddit"),
        )
        val items = NavCatalog.items(changes)
        assertTrue(items.none { it.id == "bbc" || it.id == "reddit" })
        assertEquals(NavCatalog.BUILT_IN.size - 2 + 1, items.size)

        val added = items.last()
        assertEquals("blog.example.org", added.id)
        assertEquals("读书博客", added.name)
        assertEquals(0, added.nameRes)
        assertEquals(NavSection.BOOKS, added.section)
        assertFalse(added.builtin)
    }

    @Test
    fun a_site_the_reader_asks_for_is_made_from_the_address() {
        val site = NavCatalog.customSite("我的阅读站", "reading.example.org/library", NavSection.SOCIAL, emptySet())
        assertEquals("https://reading.example.org/library", site!!.url)
        assertEquals("reading.example.org", site.id)
        assertEquals("我的阅读站", site.name)
        assertEquals(NavSection.SOCIAL, site.section)
    }

    @Test
    fun a_site_left_without_a_name_is_called_by_its_host() {
        val site = NavCatalog.customSite("   ", "https://reading.example.org/", NavSection.NEWS, emptySet())
        assertEquals("reading.example.org", site!!.name)
    }

    @Test
    fun a_phrase_and_a_site_already_on_the_page_are_not_sites_to_add() {
        assertNull(NavCatalog.customSite("随便写点什么", "middle earth history", NavSection.BOOKS, emptySet()))
        assertNull(NavCatalog.customSite("", "reading.example.org", NavSection.BOOKS, setOf("reading.example.org")))
    }

    @Test
    fun what_the_reader_changed_survives_being_written_and_read_back() {
        val changes = NavChanges(
            added = listOf(NavSite("reading.example.org", "阅读站", "https://reading.example.org", NavSection.NEWS)),
            removed = listOf("npr"),
        )
        assertEquals(changes, NavChanges.decode(NavChanges.encode(changes)))
        assertEquals(NavSection.NEWS, changes.added.first().section)
        assertFalse(changes.untouched)
    }

    @Test
    fun words_that_are_not_the_changes_leave_the_page_as_it_ships() {
        assertEquals(NavChanges(), NavChanges.decode(null))
        assertEquals(NavChanges(), NavChanges.decode(""))
        assertEquals(NavChanges(), NavChanges.decode("not json at all"))
        assertEquals(NavChanges(), NavChanges.decode("""{"added":[{"name":"no address"}]}"""))
        assertTrue(NavChanges().untouched)
    }
}
