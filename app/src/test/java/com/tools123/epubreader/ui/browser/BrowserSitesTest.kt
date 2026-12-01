package com.tools123.epubreader.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSitesTest {

    @Test
    fun search_uses_google() {
        assertEquals("https://www.google.com/search?q=hello+world", BrowserSites.resolve("hello world"))
    }

    @Test
    fun a_bare_host_is_opened_over_https() {
        assertEquals("https://bbc.com", BrowserSites.resolve("bbc.com"))
        assertEquals("https://www.bbc.co.uk/news/world", BrowserSites.resolve("  www.bbc.co.uk/news/world "))
        assertEquals("https://example.com:8080/a?b=1", BrowserSites.resolve("example.com:8080/a?b=1"))
    }

    @Test
    fun an_address_carrying_a_scheme_is_left_as_it_is() {
        assertEquals("http://example.com", BrowserSites.resolve("http://example.com"))
        assertEquals("https://x.test/a/b", BrowserSites.resolve("https://x.test/a/b"))
    }

    @Test
    fun a_machine_on_the_phone_is_opened_without_https() {
        assertEquals("http://localhost:8000", BrowserSites.resolve("localhost:8000"))
        assertEquals("http://127.0.0.1", BrowserSites.resolve("127.0.0.1"))
    }

    @Test
    fun a_few_words_are_looked_up_rather_than_opened() {
        val url = BrowserSites.resolve("middle-earth history")
        assertTrue(url!!.startsWith(BrowserSites.SEARCH_URL))
        assertTrue(url.endsWith("middle-earth+history"))
    }

    @Test
    fun words_in_another_alphabet_are_looked_up_too() {
        val url = BrowserSites.resolve("托尔金 中土")
        assertTrue(url!!.startsWith(BrowserSites.SEARCH_URL))
    }

    @Test
    fun an_empty_bar_opens_nothing() {
        assertNull(BrowserSites.resolve(""))
        assertNull(BrowserSites.resolve("   "))
    }

    @Test
    fun a_site_is_named_by_an_address_alone() {
        assertEquals("https://manybooks.net", BrowserSites.addressOf("manybooks.net"))
        assertEquals("https://archive.org/details/texts", BrowserSites.addressOf("archive.org/details/texts"))
        assertEquals("http://localhost:8000", BrowserSites.addressOf("localhost:8000"))
    }

    @Test
    fun a_phrase_is_not_a_site() {
        assertNull(BrowserSites.addressOf("middle-earth history"))
        assertNull(BrowserSites.addressOf("托尔金 中土"))
        assertNull(BrowserSites.addressOf(""))
    }

    @Test
    fun a_narrow_bar_shows_the_page_s_host() {
        assertEquals("www.bbc.co.uk", BrowserSites.hostOf("https://www.bbc.co.uk/news/world-12345"))
        assertEquals("not a url", BrowserSites.hostOf("not a url"))
    }
}
