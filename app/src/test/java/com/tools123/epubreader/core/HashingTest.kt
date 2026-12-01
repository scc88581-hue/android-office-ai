package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HashingTest {
    @Test
    fun sha1_of_known_string() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1Hex("abc"))
    }

    @Test
    fun sha1_is_deterministic_and_differs_for_different_input() {
        assertEquals(sha1Hex("你好"), sha1Hex("你好"))
        assertNotEquals(sha1Hex("你好"), sha1Hex("你好！"))
    }
}
