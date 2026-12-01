package com.tools123.epubreader.ui.browser

import org.junit.Assert.*
import org.junit.Test

class BrowserNavigationTest {
    @Test fun preservesPageForAppLinks() {
        assertTrue(BrowserNavigation.shouldBlock("baiduboxapp://v1/easybrowse/hybrid?upgrade=1"))
        assertTrue(BrowserNavigation.shouldBlock("intent://open#Intent;scheme=test;end"))
        assertTrue(BrowserNavigation.shouldBlock("javascript:alert(1)"))
        assertFalse(BrowserNavigation.shouldBlock("https://www.baidu.com/"))
        assertFalse(BrowserNavigation.shouldBlock("about:blank"))
    }
    @Test fun onlyAcceptsWebFallbacks() {
        assertEquals("https://example.com/news?a=1", BrowserNavigation.webFallback(
            "baiduboxapp://open?url=https%3A%2F%2Fexample.com%2Fnews%3Fa%3D1"))
        assertEquals("https://example.com/", BrowserNavigation.webFallback(
            "intent://open#Intent;S.browser_fallback_url=https%3A%2F%2Fexample.com%2F;end"))
        assertNull(BrowserNavigation.webFallback("test://open?url=javascript%3Aalert(1)"))
        assertNull(BrowserNavigation.webFallback("test://open?url=%ZZ"))
    }
}
