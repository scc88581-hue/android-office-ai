package com.tools123.epubreader.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfImageSampleTest {
    @Test fun ordinaryPagesRetainResolutionAndLargePhotosStayBounded() {
        assertEquals(1, pdfImageSample(1600, 2400))
        assertEquals(4, pdfImageSample(8000, 6000))
        assertEquals(2, pdfImageSample(2049, 2048))
    }

    @Test fun panoramasAndExtremeHeadersDoNotOverflow() {
        assertEquals(8, pdfImageSample(64_000, 8))
        assertEquals(1 shl 20, pdfImageSample(Int.MAX_VALUE, Int.MAX_VALUE))
    }
}
