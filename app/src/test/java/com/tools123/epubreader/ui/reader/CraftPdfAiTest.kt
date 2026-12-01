package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.net.AiCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftPdfAiTest {
    @Test fun routesSummaryAndAskToFilesAndTranslateToTranslation() {
        assertEquals(AiCapability.FILES, CraftPdfAi.capability("ai.summary"))
        assertEquals(AiCapability.FILES, CraftPdfAi.capability("ai.ask"))
        assertEquals(AiCapability.TRANSLATION, CraftPdfAi.capability("ai.translate"))
        assertNull(CraftPdfAi.capability("ai.other"))
    }

    @Test fun putsTheDocumentInTheUserMessage() {
        val summary = CraftPdfAi.messages("ai.summary", "", "正文甲")
        assertEquals("system", summary[0].role)
        assertTrue(summary[1].text.contains("正文甲"))
        assertTrue(!summary[0].text.contains("正文甲"))
        val ask = CraftPdfAi.messages("ai.ask", "合同金额", "正文乙")
        assertTrue(ask[1].text.contains("合同金额") && ask[1].text.contains("正文乙"))
        val translated = CraftPdfAi.messages("ai.translate", "en", "正文丙")
        assertTrue(translated[1].text.contains("en") && translated[1].text.contains("正文丙"))
    }
}
