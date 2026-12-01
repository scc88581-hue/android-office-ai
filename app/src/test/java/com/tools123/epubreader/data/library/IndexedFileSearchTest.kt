package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Test

class IndexedFileSearchTest {
    @Test fun matchesFilenameKeywordsAndExactExtension() {
        assertTrue(indexedNameMatches("Weekly REPORT final.DOCX","weekly report","docx"))
        assertFalse(indexedNameMatches("Weekly report.docx.exe","weekly report","docx"))
        assertFalse(indexedNameMatches("Weekly notes.docx","weekly report","docx"))
        assertTrue(indexedNameMatches("工作总结-财务.docx","总结 财务",".docx"))
    }
    @Test fun unicodeNormalizationAndWildcardsAreLiteral() {
        assertTrue(indexedNameMatches("ＷＯＲＫ report.docx","work","docx"))
        assertFalse(indexedNameMatches("private.docx","%",""))
        assertFalse(indexedNameMatches("private.docx","_",""))
        assertFalse(indexedNameMatches("private.docx","../",""))
        assertTrue(indexedNameMatches("report_2026.docx","report_2026",""))
    }
}
