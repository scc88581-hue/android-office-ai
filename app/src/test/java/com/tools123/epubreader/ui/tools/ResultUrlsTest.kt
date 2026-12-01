package com.tools123.epubreader.ui.tools

import org.junit.Assert.*
import org.junit.Test

class ResultUrlsTest {
    @Test fun extractsWebLinksAndTrimsSurroundingPunctuation() {
        val links = resultUrls("请访问 https://example.com/a?q=1。或 www.example.org/test，继续。")
        assertEquals(listOf("https://example.com/a?q=1", "https://www.example.org/test"), links.map { it.second })
    }
    @Test fun doesNotTreatExecutableOrInvalidUrisAsWebLinks() {
        assertTrue(resultUrls("javascript:alert(1) file:///private https://").isEmpty())
    }
}
