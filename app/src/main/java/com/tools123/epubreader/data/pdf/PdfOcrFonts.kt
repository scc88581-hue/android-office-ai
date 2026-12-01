package com.tools123.epubreader.data.pdf

import android.content.Context
import android.icu.text.Bidi
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import com.tools123.epubreader.ui.reader.PdfUiFonts
import java.io.File
import java.io.IOException

/** Face instances and PDF subsets belong to a single output document. */
internal class PdfOcrFonts(context: Context, private val document: PDDocument) {
    private val catalog = PdfUiFonts(context)
    private val primary = context.assets.open("craft/fonts/LXGWWenKaiLite-Regular.ttf")
        .use { PDType0Font.load(document, it, true) }
    private val loaded = mutableMapOf<File, PDType0Font?>()
    private val byCharacter = mutableMapOf<Int, PDType0Font?>()
    private val searchFaces = mutableMapOf<Int, PDFont>()

    data class Run(val font: PDType0Font, val text: String)

    /** Returns null for lines where simple PDF placement cannot reproduce the original scan. */
    fun visibleRuns(text: String): List<Run>? {
        val runs = mutableListOf<Run>()
        val part = StringBuilder()
        var previous: PDType0Font? = null
        var complex = false
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            offset += Character.charCount(cp)
            if (needsShaping(cp)) complex = true
            val font = if (byCharacter.containsKey(cp)) byCharacter[cp] else resolve(cp).also { byCharacter[cp] = it }
            if (font == null) {
                complex = true
                continue
            }
            if (font !== previous) {
                if (previous != null) runs += Run(previous, part.toString())
                previous = font
                part.setLength(0)
            }
            part.appendCodePoint(cp)
        }
        if (complex || previous == null) return null
        runs += Run(previous, part.toString())
        return runs
    }

    private fun resolve(cp: Int): PDType0Font? {
        val value = String(Character.toChars(cp))
        fun covers(font: PDType0Font): Boolean = try {
            font.encode(value)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
        if (covers(primary)) return primary
        loaded.values.filterNotNull().firstOrNull(::covers)?.let { return it }
        for (file in catalog.filesForCodePoint(cp)) {
            val face = if (loaded.containsKey(file)) loaded[file] else {
                try {
                    file.inputStream().use { PDType0Font.load(document, it, true) }
                } catch (_: IOException) {
                    null // e.g. a CFF-flavoured face this version of PDFBox cannot subset
                } catch (_: IllegalArgumentException) {
                    null
                }.also { loaded[file] = it }
            }
            if (face != null && covers(face)) return face
        }
        return null
    }

    /**
     * Preserve the source pixels for complex or missing glyphs. Write selectable invisible text
     * with an explicit ToUnicode map (including surrogate pairs), independent of installed fonts.
     * The Type 3 glyph has an advance but no ink, so a reader can never print a substitute '?'.
     */
    @Suppress("DEPRECATION")
    fun writeSearchText(stream: PDPageContentStream, text: String, size: Float) {
        val visual = if (Bidi.requiresBidi(text.toCharArray(), 0, text.length)) {
            Bidi().apply { setPara(text, Bidi.LEVEL_DEFAULT_LTR, null) }.writeReordered(Bidi.KEEP_BASE_COMBINING.toInt())
        } else text
        if (visual != text) {
            // Glyph positions advance from the left edge of the scan rectangle. ActualText keeps
            // logical order for consumers that use the marked span instead of reading positions.
            val logical = buildString {
                append("/Span << /ActualText <FEFF")
                text.forEach { append(hexByte(it.code shr 8)).append(hexByte(it.code and 255)) }
                append("> >> BDC\n")
            }
            stream.appendRawCommands(logical)
        }
        var offset = 0
        while (offset < visual.length) {
            val block = visual.codePointAt(offset) / 255
            val hex = StringBuilder("<")
            do {
                val cp = visual.codePointAt(offset)
                hex.append(hexByte(cp % 255 + 1))
                offset += Character.charCount(cp)
            } while (offset < visual.length && visual.codePointAt(offset) / 255 == block)
            stream.setFont(searchFaces.getOrPut(block) { makeSearchFace(block) }, size)
            stream.appendRawCommands(hex.append("> Tj\n").toString())
        }
        if (visual != text) stream.appendRawCommands("EMC\n")
    }

    private fun makeSearchFace(block: Int): PDFont {
        val first = block * 255
        val count = minOf(255, Character.MAX_CODE_POINT - first + 1)
        val widths = COSArray()
        val differences = COSArray().apply { add(COSInteger.ONE) }
        val blank = COSName.getPDFName("blank")
        repeat(count) {
            widths.add(COSInteger.get(1000))
            differences.add(blank)
        }
        fun pdfStream(contents: String) = PDStream(document, contents.byteInputStream(Charsets.US_ASCII), COSName.FLATE_DECODE)
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
            append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
            append("/CMapName /OCRUnicode").append(block).append(" def\n/CMapType 2 def\n")
            append("1 begincodespacerange\n<01> <FF>\nendcodespacerange\n")
            (1..count).filter { first + it - 1 !in 0xD800..0xDFFF }.chunked(100).forEach { group ->
                append(group.size).append(" beginbfchar\n")
                for (code in group) {
                    append('<').append(hexByte(code)).append("> <")
                    Character.toChars(first + code - 1).forEach { ch ->
                        append(hexByte(ch.code shr 8)).append(hexByte(ch.code and 255))
                    }
                    append(">\n")
                }
                append("endbfchar\n")
            }
            append("endcmap CMapName currentdict /CMap defineresource pop end end\n")
        }
        val font = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.FONT)
            setItem(COSName.SUBTYPE, COSName.TYPE3)
            setItem(COSName.FONT_BBOX, COSArray().apply {
                listOf(0, 0, 1000, 1000).forEach { add(COSInteger.get(it.toLong())) }
            })
            setItem(COSName.FONT_MATRIX, COSArray().apply {
                listOf(.001f, 0f, 0f, .001f, 0f, 0f).forEach { add(COSFloat(it)) }
            })
            setInt(COSName.FIRST_CHAR, 1)
            setInt(COSName.LAST_CHAR, count)
            setItem(COSName.WIDTHS, widths)
            setItem(COSName.ENCODING, COSDictionary().apply {
                setItem(COSName.TYPE, COSName.ENCODING)
                setItem(COSName.DIFFERENCES, differences)
            })
            setItem(COSName.RESOURCES, COSDictionary())
            setItem(COSName.CHAR_PROCS, COSDictionary().apply { setItem(blank, pdfStream("1000 0 d0\n")) })
            setItem(COSName.TO_UNICODE, pdfStream(cmap))
        }
        return PDType3Font(font)
    }

    private fun hexByte(value: Int): String = value.toString(16).padStart(2, '0')

    private fun needsShaping(cp: Int): Boolean {
        // PDFBox showText maps characters to glyphs without bidi, mark positioning, or GSUB.
        return Character.getType(cp) in markTypes || cp == 0x200C || cp == 0x200D || cp in 0x1F000..0x1FAFF ||
            Character.UnicodeScript.of(cp) !in simpleScripts
    }

    private companion object {
        val markTypes = setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt())
        val simpleScripts = setOf("COMMON", "LATIN", "GREEK", "CYRILLIC", "HAN", "HIRAGANA", "KATAKANA",
            "HANGUL", "BOPOMOFO", "ARMENIAN", "GEORGIAN").map(Character.UnicodeScript::valueOf).toSet()
    }
}
