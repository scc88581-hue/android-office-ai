package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockKindTest {

    @Test
    fun a_poem_stays_a_poem_and_is_not_answered_as_prose() {
        val verse = "The wraith bowed low,\nthe door stood wide,\nthe hall was cold."
        assertEquals(BlockKind.POETRY, BlockKind.detect("div", verse, lineBreaks = 2))
        assertEquals(BlockKind.POETRY, BlockKind.detect("div", "The wraith bowed low, and the door stood wide", marks = "poem"))
        assertEquals(BlockKind.POETRY, BlockKind.detect("blockquote", "一行诗\n另一行诗\n第三行诗", marks = "verse", lineBreaks = 2))
    }

    @Test
    fun a_block_of_code_keeps_its_names_out_of_the_translation() {
        val code = "fun wraith(name: String) {\n  return hall.open(name);\n}\n"
        assertEquals(BlockKind.CODE, BlockKind.detect("pre", code))
        assertEquals(BlockKind.CODE, BlockKind.detect("p", code))
        assertEquals(BlockKind.CODE, BlockKind.detect("div", code, marks = "highlight"))
    }

    @Test
    fun a_line_of_dialogue_is_marked_as_one() {
        assertEquals(BlockKind.DIALOGUE, BlockKind.detect("p", "\u201CNeln, the door is open.\u201D"))
        assertEquals(BlockKind.DIALOGUE, BlockKind.detect("p", "\u2014 He bowed, and left."))
    }

    @Test
    fun the_shape_of_a_block_names_its_kind() {
        assertEquals(BlockKind.HEADING, BlockKind.detect("h2", "The Terrace"))
        assertEquals(BlockKind.CAPTION, BlockKind.detect("figcaption", "The hall, as drawn by Ather"))
        assertEquals(BlockKind.FOOTNOTE, BlockKind.detect("sup", "2. See the second ledger."))
        assertEquals(BlockKind.LIST, BlockKind.detect("li", "A roster of the dead"))
    }

    @Test
    fun a_running_paragraph_is_prose() {
        assertEquals(
            BlockKind.PROSE,
            BlockKind.detect(
                "p",
                "Neln crossed the hall while the lamps went out one by one, and the cold came in off the terrace.",
            ),
        )
    }

    @Test
    fun a_wire_label_that_is_not_a_kind_still_means_prose() {
        assertEquals(BlockKind.PROSE, BlockKind.fromWire("nonsense"))
        assertEquals(BlockKind.PROSE, BlockKind.fromWire(null))
        assertEquals(BlockKind.POETRY, BlockKind.fromWire("POETRY"))
    }
}
