package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Test

class DocumentPassagesTest {
    @Test fun bm25FindsRareTermsAndAddsAdjacentContextWithoutCrossingPages() {
        val doc=DocumentPassages(listOf(
            DocumentSourceBlock("Background orchard information",page=1),
            DocumentSourceBlock("Orchid code is ALPHA749",page=2),
            DocumentSourceBlock("This code expires in December",page=2),
            DocumentSourceBlock("Unrelated page",page=3)))
        val hits=doc.retrieve("Orchid")
        assertEquals(listOf(2),hits.direct)
        assertEquals(listOf(2,3),hits.ids)
        assertTrue(hits.text.contains("Page 2"))
        assertFalse(hits.text.contains("Unrelated"))
    }
    @Test fun doesNotMatchPartialWordsAndHandlesChineseAndNormalizedEnglish() {
        val doc=DocumentPassages("The concatenate function.\nThe cat sleeps.\n项目预算为150万元。\nOrchid code")
        assertEquals(listOf(2),doc.retrieve("cat").direct)
        assertEquals(listOf(3),doc.retrieve("项目预算").direct)
        assertEquals(listOf(4),doc.retrieve("ＯＲＣＨＩＤ").direct)
        assertTrue(doc.retrieve("totallymissing").ids.isEmpty())
    }
    @Test fun longParagraphChunksAreExactAndNeverSplitSurrogatePairs() {
        val text="开始 "+"a".repeat(1395)+"😀"+"z".repeat(2000)
        val doc=DocumentPassages(listOf(DocumentSourceBlock(text,section="章一",paragraph=7,line=12)))
        assertEquals(text,doc.entries.joinToString("") { it.text })
        doc.entries.forEach {
            assertEquals(text.substring(it.start,it.end),it.text)
            assertFalse(it.text.last().isHighSurrogate())
            assertEquals(7,it.source.paragraph)
        }
    }
    @Test fun tableCellResultsIncludeHeaderAndKeepTheirSourcePosition() {
        val doc=DocumentPassages((1..12).map { DocumentSourceBlock(if(it==1) "Item | Budget" else "Project$it | ${it*10}",section="Costs",table=1,row=it,paragraph=it) })
        val hits=doc.retrieve("Project10")
        assertTrue(1 in hits.ids);assertTrue(10 in hits.ids)
        assertTrue(hits.text.contains("Table 1, row 10"))
    }
    @Test fun citationsAreGroundedAndPartialRenderingIsAppendOnly() {
        val source="00000000-0000-0000-0000-000000000001"
        val raw="Budget 150 [S2]. Unknown [S999]."
        var previous=""
        for(i in 0..raw.length) {
            val next=renderDocumentCitations(raw.take(i),source,setOf(2),false)
            assertTrue("$previous -> $next",next.startsWith(previous));previous=next
        }
        val result=renderDocumentCitations(raw,source,setOf(2),true)
        assertTrue(result.contains("reader-source:$source:2"));assertFalse(result.contains("999"))
        assertTrue(renderDocumentCitations("No inline citations",source,setOf(2),true).contains("reader-source:$source:2"))
    }
}
