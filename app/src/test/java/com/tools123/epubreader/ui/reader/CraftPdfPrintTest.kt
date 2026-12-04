package com.tools123.epubreader.ui.reader

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.Assert.*
import org.junit.Test

class CraftPdfPrintTest {
    @Test fun rotatedCropBoxDeterminesPrintSize() {
        val page = PDPage(PDRectangle(600f, 800f)).apply { cropBox = PDRectangle(50f, 60f, 320f, 200f) }
        for (angle in listOf(0, 90, 180, 270)) {
            page.rotation = angle
            assertEquals(if (angle % 180 == 0) 320f to 200f else 200f to 320f, page.printSize())
        }
    }

    @Test fun printFormPlacesTheVisibleCropCornerAtTheRequestedPosition() {
        PDDocument().use { input ->
            val slide = PDPage(PDRectangle(600f, 800f)).apply { cropBox = PDRectangle(50f, 60f, 320f, 200f) }
            input.addPage(slide)
            PDDocument().use { output ->
                val target = PDPage().also(output::addPage)
                PDPageContentStream(output, target).use {
                    it.drawPrintForm(input, slide, LayerUtility(output), null, 14f, 21f, 640f, 400f)
                }
                val placement = PDFStreamParser(target).apply { parse() }.tokens.filterIsInstance<COSNumber>()
                val form = target.resources.getXObject(target.resources.xObjectNames.single()) as PDFormXObject
                assertEquals(14f, placement[4].floatValue() + placement[0].floatValue() * (50f + form.matrix.translateX), 0.001f)
                assertEquals(21f, placement[5].floatValue() + placement[3].floatValue() * (60f + form.matrix.translateY), 0.001f)
            }
        }
    }

    @Test fun blackAndWhiteSlidePrintKeepsBlankPagesAndDoesNotChangeSharedResources() {
        PDDocument().use { input ->
            val blank = PDPage().also(input::addPage)
            val shared = PDResources()
            val image = COSName.getPDFName("Artwork")
            shared.put(image, PDImageXObject(input))
            val slide = PDPage().apply { resources = shared }.also(input::addPage)
            val sibling = PDPage().apply { resources = shared }.also(input::addPage)
            val empty = PDFormXObject(input).apply { bBox = PDRectangle(1f, 1f) }
            PDDocument().use { output ->
                val layers = LayerUtility(output)
                for (source in listOf(blank, slide)) {
                    val target = PDPage().also(output::addPage)
                    PDPageContentStream(output, target).use {
                        it.drawPrintForm(input, source, layers, empty, 0f, 0f, 612f, 792f)
                    }
                }
                assertEquals(2, output.numberOfPages)
                val resources = output.getPage(1).resources
                val form = resources.getXObject(resources.xObjectNames.single()) as PDFormXObject
                assertTrue(form.resources.getXObject(image) is PDFormXObject)
            }
            assertNull(blank.resources)
            assertTrue(slide.resources.isImageXObject(image))
            assertTrue(sibling.resources.isImageXObject(image))
        }
    }
}
