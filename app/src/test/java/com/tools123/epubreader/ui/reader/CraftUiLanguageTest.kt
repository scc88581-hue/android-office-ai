package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class CraftUiLanguageTest {
    @Test fun keepsScriptAndRegionTheCatalogsAlreadyUnderstand() {
        assertEquals("zh-Hans", craftCatalogTag("zh-Hans"))
        assertEquals("zh-Hant-TW", craftCatalogTag("zh_Hant_TW"))
        assertEquals("pt-BR", craftCatalogTag("pt-BR"))
        assertEquals("en-US", craftCatalogTag("en-US"))
    }

    @Test fun barePortugueseUsesTheBrazilianCatalog() {
        assertEquals("pt-BR", craftCatalogTag("pt"))
        assertEquals("pt-BR", craftCatalogTag("pt-PT"))
    }

    @Test fun aBlankTagFallsBackToEnglish() {
        assertEquals("en", craftCatalogTag("  "))
    }
}
