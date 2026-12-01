package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderProgressRulesTest {

    @Test
    fun same_chapter_lower_ratio_is_not_persisted() {
        assertFalse(
            ReaderProgressRules.shouldPersist(
                currentHref = "ch3.xhtml",
                storedHref = "ch3.xhtml",
                newRatio = 0f,
                storedRatio = 0.96f,
            ),
        )
    }

    @Test
    fun same_chapter_equal_or_higher_ratio_is_persisted() {
        assertTrue(
            ReaderProgressRules.shouldPersist(
                currentHref = "ch3.xhtml",
                storedHref = "ch3.xhtml",
                newRatio = 0.96f,
                storedRatio = 0.96f,
            ),
        )
        assertTrue(
            ReaderProgressRules.shouldPersist(
                currentHref = "ch3.xhtml",
                storedHref = "ch3.xhtml",
                newRatio = 1f,
                storedRatio = 0.96f,
            ),
        )
    }

    @Test
    fun different_chapter_always_persists() {
        assertTrue(
            ReaderProgressRules.shouldPersist(
                currentHref = "ch4.xhtml",
                storedHref = "ch3.xhtml",
                newRatio = 0f,
                storedRatio = 0.96f,
            ),
        )
        assertTrue(
            ReaderProgressRules.shouldPersist(
                currentHref = "ch4.xhtml",
                storedHref = null,
                newRatio = 0f,
                storedRatio = 0f,
            ),
        )
    }

    @Test
    fun blank_href_is_never_persisted() {
        assertFalse(
            ReaderProgressRules.shouldPersist(
                currentHref = "",
                storedHref = null,
                newRatio = 0.5f,
                storedRatio = 0f,
            ),
        )
    }
}
