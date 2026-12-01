package com.tools123.epubreader.debug

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.tools123.epubreader.data.document.office.DocxLayout
import com.tools123.epubreader.data.document.office.OfficeGlyphs
import com.tools123.epubreader.data.document.office.OfficePage
import com.tools123.epubreader.data.document.office.OfficePicture
import com.tools123.epubreader.data.document.office.OfficeZip
import com.tools123.epubreader.data.document.office.PptxLayout
import com.tools123.epubreader.data.document.office.XlsxLayout
import com.tools123.epubreader.data.document.office.XmlParse
import com.tools123.epubreader.data.pdf.OfficePdf
import java.io.File

/**
 * Debug-only Office engine bench, started straight from adb so no shelf or reader flow is involved:
 *
 *   adb shell am start -n com.tools123.epubreader/.debug.OfficeBenchActivity --es kind docx --ei rounds 3
 *
 * It takes the largest Word, Excel or PowerPoint file the app already holds and measures the two XML
 * engines against the same file: the platform streaming reader the app now uses, and the lenient
 * reader kept as a fallback. Each run reports how long reading the parts, laying the file out and
 * writing the PDF behind it takes, plus a signature of the laid out marks so the two engines can be
 * compared for identical output. Results are logged with tag OfficeBench and shown on screen.
 */
class OfficeBenchActivity : Activity() {

    companion object {
        const val TAG = "OfficeBench"
        private val KINDS = listOf("docx", "xlsx", "pptx")
    }

    private val views = StringBuilder()
    private var output: TextView? = null

    private fun say(line: String) {
        Log.i(TAG, line)
        views.append(line).append('\n')
        runOnUiThread { output?.text = views.toString() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        val text = TextView(this)
        text.textSize = 12f
        text.setTextIsSelectable(true)
        scroll.addView(text)
        output = text
        setContentView(scroll)

        val kind = intent.getStringExtra("kind") ?: "all"
        val rounds = intent.getIntExtra("rounds", 3)
        Thread { run(kind, rounds) }.start()
    }

    private fun run(kind: String, rounds: Int) {
        val wanted = if (kind == "all") KINDS else listOf(kind)
        for (extension in wanted) {
            val file = largestBookFile(extension)
            if (file == null) {
                say("skip kind=$extension reason=no file in app storage")
                continue
            }
            say("file kind=$extension name=${file.name} bytes=${file.length()}")
            measure(file, extension, rounds)
        }
        say("end")
    }

    private fun largestBookFile(extension: String): File? {
        val root = File(filesDir, "books")
        val books = root.listFiles()?.toList().orEmpty()
        return books.flatMap { book ->
            listOfNotNull(book.resolve("book.$extension")) + book.listFiles()?.toList().orEmpty()
        }.filter { it.isFile && it.extension == extension }
            .maxByOrNull { it.length() }
    }

    private fun measure(file: File, extension: String, rounds: Int) {
        var streamMarks: List<String> = emptyList()
        var lenientMarks: List<String> = emptyList()
        val withPdf = intent.getStringExtra("pdf") != "false"
        for (engine in listOf("stream", "lenient")) {
            XmlParse.lenientFirst = engine == "lenient"
            try {
                val parts = timeParts(file, extension, rounds)
                val layoutMs = timeLayout(file, extension, rounds)
                val pages = layout(file, extension)
                val pdfMs = if (withPdf) timePdf(pages, rounds) else "skipped"
                val marks = fingerprints(pages)
                say(
                    "engine=$engine parts_ms=$parts layout_ms=$layoutMs pdf_ms=$pdfMs " +
                        "pages=${pages.size} ${counts(pages)} marks=${marks.size}",
                )
                if (engine == "stream") streamMarks = marks else lenientMarks = marks
            } catch (t: Throwable) {
                say("engine=$engine failed: $t")
            }
        }
        XmlParse.lenientFirst = false
        say("output_identical=${streamMarks == lenientMarks}")
        if (streamMarks != lenientMarks) {
            var shown = 0
            val size = maxOf(streamMarks.size, lenientMarks.size)
            var index = 0
            while (index < size && shown < 8) {
                val a = streamMarks.getOrNull(index) ?: "-"
                val b = lenientMarks.getOrNull(index) ?: "-"
                if (a != b) {
                    say("diff#$index stream=${show(a)} lenient=${show(b)}")
                    shown += 1
                }
                index += 1
            }
        }
    }

    private fun show(value: String): String = value.replace(' ', '·').replace("\n", "\\n")

    private fun counts(pages: List<OfficePage>): String {
        var glyphs = 0
        var pictures = 0
        var boxes = 0
        for (page in pages) {
            for (mark in page.marks) {
                when (mark) {
                    is OfficeGlyphs -> glyphs += 1
                    is OfficePicture -> pictures += 1
                    else -> boxes += 1
                }
            }
        }
        return "glyphs=$glyphs pictures=$pictures boxes=$boxes"
    }

    /**
     * One canonical line per mark, in reading order, so two engines can be compared mark by mark and
     * the first difference can be named.
     */
    private fun fingerprints(pages: List<OfficePage>): List<String> {
        val out = ArrayList<String>(pages.size * 40)
        pages.forEachIndexed { page, model ->
            out += "page$page ${model.width}|${model.height}"
            for (mark in model.marks) {
                when (mark) {
                    is OfficeGlyphs -> out +=
                        "g$page ${mark.text}|${mark.x}|${mark.baseline}|${mark.size}|${mark.bold}|${mark.italic}|${mark.color}"
                    is OfficePicture -> out +=
                        "p$page ${mark.x}|${mark.y}|${mark.width}|${mark.height}|${mark.bytes.size}|${mark.rotation}"
                    else -> out += "b$page $mark"
                }
            }
        }
        return out
    }

    /** Reading the parts that carry the content, which is the part the engine decides. */
    private fun timeParts(file: File, extension: String, rounds: Int): String {
        var best = Long.MAX_VALUE
        repeat(rounds + 1) { round ->
            val start = SystemClock.elapsedRealtime()
            OfficeZip.open(file) { zip ->
                for (name in mainParts(zip, extension)) OfficeZip.parse(zip, name)
            }
            if (round > 0) best = minOf(best, SystemClock.elapsedRealtime() - start)
        }
        return best.toString()
    }

    private fun mainParts(zip: java.util.zip.ZipFile, extension: String): List<String> {
        val names = zip.entries().toList().map { it.name }
        return when (extension) {
            "docx" -> names.filter { it == "word/document.xml" || it == "word/styles.xml" || it == "word/numbering.xml" }
            "xlsx" -> names.filter {
                (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) ||
                    it == "xl/sharedStrings.xml" || it == "xl/styles.xml"
            }
            else -> names.filter {
                it.startsWith("ppt/slides/slide") && it.endsWith(".xml") && "/_rels/" !in it
            }
        }
    }

    private fun timeLayout(file: File, extension: String, rounds: Int): String {
        var best = Long.MAX_VALUE
        repeat(rounds + 1) { round ->
            val start = SystemClock.elapsedRealtime()
            layout(file, extension)
            if (round > 0) best = minOf(best, SystemClock.elapsedRealtime() - start)
        }
        return best.toString()
    }

    private fun layout(file: File, extension: String): List<OfficePage> = when (extension) {
        "docx" -> DocxLayout.read(file)
        "xlsx" -> XlsxLayout.read(file)
        else -> PptxLayout.read(file)
    }

    private fun timePdf(pages: List<OfficePage>, rounds: Int): String {
        val target = File(cacheDir, "officebench.pdf")
        var best = Long.MAX_VALUE
        var phases = ""
        repeat(rounds + 1) { round ->
            val seen = LinkedHashMap<String, Long>()
            val start = SystemClock.elapsedRealtime()
            OfficePdf.write(target, pages) { name, ms -> seen[name] = ms }
            val total = SystemClock.elapsedRealtime() - start
            if (round > 0) {
                best = minOf(best, total)
                phases = seen.entries.joinToString(" ") { "${it.key}=${it.value}" }
            }
        }
        target.delete()
        return "$best pdf_phases($phases)"
    }
}
