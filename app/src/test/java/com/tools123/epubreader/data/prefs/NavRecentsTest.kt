package com.tools123.epubreader.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavRecentsTest {

    @Test
    fun a_site_used_goes_to_the_front_and_stays_listed_once() {
        var recents = NavRecents()
        recents = recents.used("https://example.org/")
        recents = recents.used("https://other.example/")
        assertEquals(listOf("other.example", "example.org"), recents.sites.map { it.host })

        recents = recents.used("https://example.org/news")
        assertEquals(listOf("example.org", "other.example"), recents.sites.map { it.host })
        assertEquals(2, recents.sites.size)
    }

    @Test
    fun a_page_deep_inside_a_site_names_the_site_that_was_used() {
        val used = NavRecents().used("https://standardebooks.org/ebooks/bram-stoker/dracula/chapter-1")
        assertEquals(listOf(RecentSite("standardebooks.org", "https://standardebooks.org/")), used.sites)

        val capital = NavRecents().used("https://Reading.Example.Org/A")
        assertEquals("reading.example.org", capital.sites.single().host)
    }

    @Test
    fun only_the_sites_used_most_lately_are_kept() {
        var recents = NavRecents()
        (1..12).forEach { recents = recents.used("https://site$it.example/") }

        assertEquals(NavRecents.LIMIT, recents.sites.size)
        assertEquals("site12.example", recents.sites.first().host)
        assertTrue(recents.sites.none { it.host == "site1.example" || it.host == "site2.example" })
    }

    @Test
    fun a_site_is_let_go_by_any_address_of_its_own() {
        val recents = NavRecents().used("https://reading.example.org/library").used("https://other.example/")
        assertEquals(2, recents.sites.size)

        assertEquals(1, recents.cleared("https://reading.example.org/book/7?q=1").sites.size)
        assertEquals("other.example", recents.cleared("https://reading.example.org/").sites.first().host)
    }

    @Test
    fun an_address_that_names_no_site_changes_nothing() {
        val recents = NavRecents().used("https://example.org/")
        assertEquals(recents, recents.used("middle earth"))
        assertEquals(recents, recents.used(""))
        assertEquals(recents, recents.cleared("a few words"))
    }

    @Test
    fun a_machine_on_the_local_network_keeps_its_address_and_port() {
        val used = NavRecents().used("http://192.168.1.10:8000/books/torben")
        assertEquals("http://192.168.1.10:8000/", used.sites.single().url)
    }

    @Test
    fun what_was_used_survives_being_written_and_read_back() {
        val recents = NavRecents().used("https://example.org/a").used("https://other.example/b")
        assertEquals(recents, NavRecents.decode(NavRecents.encode(recents)))
    }

    @Test
    fun words_that_are_not_the_recent_sites_leave_the_list_empty() {
        assertEquals(NavRecents(), NavRecents.decode(null))
        assertEquals(NavRecents(), NavRecents.decode(""))
        assertEquals(NavRecents(), NavRecents.decode("not json at all"))
        assertEquals(NavRecents(), NavRecents.decode("""{"sites":[{"url":"no host"}]}"""))
        assertTrue(NavRecents().empty)
    }
}
