package com.tools123.epubreader.ui.tools

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoResultSelectionTest {
    @Test fun noSelectionCopiesWholeResult() {
        assertEquals("原文第一行\n第二行", selectedOrAll(TextFieldValue("原文第一行\n第二行", TextRange(3))))
    }
    @Test fun forwardAndReverseSelectionsCopyOnlySelectedText() {
        val text = "你好，世界！"
        assertEquals("世界", selectedOrAll(TextFieldValue(text, TextRange(3, 5))))
        assertEquals("世界", selectedOrAll(TextFieldValue(text, TextRange(5, 3))))
    }
    @Test fun multilineSelectionPreservesLineBreaks() {
        assertEquals("a\nb", selectedOrAll(TextFieldValue("xa\nby", TextRange(1, 4))))
    }
}
