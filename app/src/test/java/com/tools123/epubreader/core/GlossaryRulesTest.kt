package com.tools123.epubreader.core

import org.junit.Assert.*
import org.junit.Test

class GlossaryRulesTest {
    @Test fun importsValidateAndResolveDuplicates() {
        val parsed = GlossaryRules.parse("\uFEFFsource,target\nLindon,林登\n\"Valley, Sacred\",圣谷\nlindon,林顿\nbad\n", "csv")
        assertEquals(2, parsed.pairs.size)
        assertEquals(1, parsed.duplicates)
        assertEquals(listOf(5), parsed.invalidLines)
        assertEquals("林顿", parsed.pairs.first().target)
        assertEquals("Valley, Sacred", parsed.pairs.last().source)
        assertEquals(listOf(TermPair("Lindon", "林登")), GlossaryRules.parse("Lindon\t林登", "tsv").pairs)
    }
    @Test fun findsLateRelevantEntriesInLargeGlossary() {
        val entries = (0..9998).map { TermPair("Unrelated$it", "无关$it") } + TermPair("Lindon", "林登")
        assertEquals(listOf("Lindon = 林登"), GlossaryRules.select(entries, emptyList(), "Lindon entered the valley."))
    }
    @Test fun boundsPromptAndDoesNotMatchInsideEnglishWords() {
        assertTrue(GlossaryRules.select(listOf(TermPair("art", "艺术")), emptyList(), "depart").isEmpty())
        val entries = (0..100).map { TermPair("Term$it", "译".repeat(100)) }
        val result = GlossaryRules.select(entries, emptyList(), entries.joinToString(" ") { it.source })
        assertTrue(result.size <= GlossaryRules.PROMPT_ENTRIES)
        assertTrue(result.sumOf { it.length + 1 } <= GlossaryRules.PROMPT_CHARS)
    }
    @Test fun manualTranslationWinsAndChineseTermsMatch() {
        val manual = listOf(TermPair("Lindon", "林登"), TermPair("圣谷", "Sacred Valley"))
        val learned = listOf(TermPair("lindon", "错误"))
        val result = GlossaryRules.select(manual, learned, "LINDON 走进圣谷。")
        assertEquals(2, result.size)
        assertTrue(result.contains("Lindon = 林登"))
        assertFalse(result.any { it.contains("错误") })
    }
    @Test fun mergeAndSerializationPreserveEditedPairs() {
        val merged = GlossaryRules.merge(listOf(TermPair("Lindon", "林登")), listOf(TermPair("lindon", "林顿")))
        assertEquals(1, merged.size)
        assertEquals(merged, GlossaryRules.parse(GlossaryRules.encode(merged)).pairs)
    }
}
