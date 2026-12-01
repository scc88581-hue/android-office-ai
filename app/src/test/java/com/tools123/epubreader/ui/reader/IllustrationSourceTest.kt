package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IllustrationSourceTest {
    @Test fun acceptsCurrentBookAndEmbeddedImages() {
        assertTrue(isBookIllustrationSource("https://$BOOK_ASSET_HOST/book/a/extracted/images/p.png", "a"))
        assertTrue(isBookIllustrationSource("data:image/png;base64,AAAA", "a"))
    }

    @Test fun rejectsExternalAndOtherBookImages() {
        assertFalse(isBookIllustrationSource("https://example.com/book/a/extracted/p.png", "a"))
        assertFalse(isBookIllustrationSource("https://$BOOK_ASSET_HOST/book/b/extracted/p.png", "a"))
        assertFalse(isBookIllustrationSource("https://$BOOK_ASSET_HOST/book/a/extracted/../../b/extracted/p.png", "a"))
    }
}
