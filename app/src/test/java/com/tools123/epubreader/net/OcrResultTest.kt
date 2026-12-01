package com.tools123.epubreader.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.*
import org.junit.Test

class OcrResultTest {
    @Test fun qwenPixelsUseUploadedImageDimensions() {
        val words = Json.parseToJsonElement("""[{"text":"Order: LIB-742","location":[33,102,319,102,319,142,33,142]}]""").jsonArray
        val result = parseOcrLines(words, 820, 244, pixels = true)
        assertEquals("Order: LIB-742", result.text)
        assertEquals(33f / 820, result.boxes.single().left, .00001f)
        assertEquals(142f / 244, result.boxes.single().bottom, .00001f)
    }

    @Test fun invalidBoxKeepsTextAndPlainNumbersStayIntact() {
        val result = parseOcrText("""{"lines":[{"text":"A","bbox":[0,0,1,0.5]},{"text":"B","bbox":[10,2,3,4]}]}""")
        assertEquals("A\nB", result.text)
        assertEquals(1, result.boxes.size)
        val csv = "100,200,300,400,90,total"
        assertEquals(csv, parseOcrText(csv).text)
        assertTrue(parseOcrText(csv).boxes.isEmpty())
    }
}
