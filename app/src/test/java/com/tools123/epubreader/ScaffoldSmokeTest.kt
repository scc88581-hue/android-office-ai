package com.tools123.epubreader

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ScaffoldSmokeTest {

    @Test
    fun scaffoldCompiles() {
        assertEquals(4, 2 + 2)
    }

    @Test
    fun coroutinesTestClasspathWorks() = runTest {
        assertEquals("AI EPUB", "AI EPUB")
    }

}
