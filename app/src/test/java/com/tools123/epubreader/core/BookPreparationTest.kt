package com.tools123.epubreader.core

import org.junit.Assert.*
import org.junit.Test

class BookPreparationTest {
    @Test fun preservesLongRunsWithoutSplittingUnicodePairs() {
        val text = "x".repeat(699) + "🐋" + "很长的句子".repeat(900) + "。 End."
        val pieces = ProsePieces.split(text)
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.all { it.length <= 700 && !it.last().isHighSurrogate() })
    }

    @Test fun findsRecurringNameAcrossDistantChapters() {
        val found = TermScan.bookCandidates(sequenceOf("Call me Ishmael.", "a later chapter", "asked Ishmael to return."))
        assertEquals(2, found.single { it.source == "Ishmael" }.count)
    }
}
