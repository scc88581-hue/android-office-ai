package com.tools123.epubreader.ui.reader

import org.junit.Assert.*
import org.junit.Test

class BookIllustrationTest {
    @Test fun onlyCurrentBookAssetsOrEmbeddedImagesAreAllowed() {
        assertTrue(isBookIllustrationSource("https://appassets.androidplatform.net/book/a/extracted/image.png", "a"))
        assertTrue(isBookIllustrationSource("data:image/png;base64,AAAA", "a"))
        assertFalse(isBookIllustrationSource("https://example.com/image.png", "a"))
        assertFalse(isBookIllustrationSource("https://appassets.androidplatform.net/book/b/extracted/image.png", "a"))
        assertFalse(isBookIllustrationSource("https://appassets.androidplatform.net/book/a/extracted/../../b/image.png", "a"))
        assertFalse(isBookIllustrationSource("file:///etc/passwd", "a"))
        assertFalse(isBookIllustrationSource("data:text/html,hello", "a"))
    }
    @Test fun sourceCannotInjectMarkupIntoViewer() {
        val html = illustrationHtml("image\" onerror=\"alert(1)<&")
        assertTrue(html.contains("&quot;"))
        assertTrue(html.contains("&lt;&amp;"))
        assertFalse(html.contains("src=\"image\" onerror="))
        assertTrue(html.contains("user-scalable=yes"))
    }
    @Test fun bridgeCarriesImageSourceWithoutChangingChapter() {
        val events = mutableListOf<ReaderEvent>()
        ReaderBridge(events::add).onImageClick("https://appassets.androidplatform.net/book/a/extracted/image.png")
        assertEquals(1, events.size)
        assertTrue(events.single() is ReaderEvent.ImageClick)
    }
}
