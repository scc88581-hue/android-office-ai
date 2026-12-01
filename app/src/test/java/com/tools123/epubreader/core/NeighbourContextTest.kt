package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeighbourContextTest {

    @Test
    fun a_paragraph_is_given_the_sentence_before_and_the_one_after() {
        val context = NeighbourContext.of("Neln raised his hand.", "The Wraith bowed back.")
        assertEquals("前：Neln raised his hand.\n后：The Wraith bowed back.", context)
    }

    @Test
    fun a_paragraph_at_the_edge_of_a_chapter_carries_what_there_is() {
        assertEquals("后：The Wraith bowed back.", NeighbourContext.of(null, "The Wraith bowed back."))
        assertEquals("前：Neln raised his hand.", NeighbourContext.of("Neln raised his hand.", null))
        assertNull(NeighbourContext.of(null, null))
        assertNull(NeighbourContext.of("   ", ""))
    }

    @Test
    fun the_neighbours_stay_short_enough_to_leave_room_for_the_paragraph() {
        val long = "a".repeat(400)
        val context = NeighbourContext.of(long, long, radius = 20)!!
        assertTrue(context.contains("前：" + "a".repeat(20)))
        assertTrue(context.contains("后：" + "a".repeat(20)))
        assertEquals("前：" + "a".repeat(20) + "\n后：" + "a".repeat(20), context)
    }

    @Test
    fun every_paragraph_of_a_chapter_gets_its_own_neighbours() {
        val units = listOf(
            TranslateUnit("p0", "one"),
            TranslateUnit("p1", "two"),
            TranslateUnit("p2", "three"),
        )
        val with = NeighbourContext.attach(units)
        assertEquals("后：two", with[0].context)
        assertEquals("前：one\n后：three", with[1].context)
        assertEquals("前：two", with[2].context)
        assertEquals("two", with[1].text)
    }

    @Test
    fun a_context_a_caller_already_knows_stays_in_front() {
        val units = listOf(
            TranslateUnit("p0", "one", context = "上一章的最后一段"),
            TranslateUnit("p1", "two"),
        )
        val with = NeighbourContext.attach(units)
        assertEquals("上一章的最后一段\n后：two", with[0].context)
    }
}
