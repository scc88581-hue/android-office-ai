package com.tools123.epubreader.debug

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.repo.Conversion
import com.tools123.epubreader.data.pdf.*
import com.tools123.epubreader.ui.reader.CraftToolHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import java.io.File

/** Debug-only end-to-end conversions, including the actual Android message bridge. */
class CraftToolsBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = File(intent.getStringExtra("path") ?: "/sdcard/Download/Craft-UI-tests")
        val conversions = (application as Tools123ReaderApp).container.conversions
        fun book(ext: String, mark: String = "A"): BookEntity {
            val f = File(root, "Craft-$mark.$ext")
            return BookEntity(f.path, "Craft-tool-$mark-$ext", null, null, null, f.path, 0, 0, 0, format = ext.uppercase())
        }
        setContent {
            var status by remember { mutableStateOf("Running tools regression") }
            MaterialTheme { Box(Modifier.fillMaxSize()) {
                CraftToolHost()
                Surface(Modifier.fillMaxSize()) { Text(status) }
            } }
            LaunchedEffect(Unit) {
                try {
                    suspend fun pass(label: String, result: com.tools123.epubreader.data.repo.ConvertedFile) {
                        check(result.file.length() > 20) { "$label empty" }
                        if (result.mime == "application/pdf" && label != "encrypt") {
                            check(CraftDocumentTools.count(applicationContext, result.file) > 0)
                        }
                        Log.i("CraftToolsTest", "PASS $label bytes=${result.file.length()}")
                        status = "PASS $label"
                    }
                    for (ext in listOf("docx", "xlsx", "pptx")) pass("office-$ext", conversions.officeToPdf(book(ext)))
                    pass("pdf-word", conversions.convert(book("pdf"), Conversion.PDF_TO_WORD))
                    pass("pdf-images", conversions.convert(book("pdf"), Conversion.PDF_TO_IMAGES))
                    pass("pdf-long", conversions.convert(book("pdf"), Conversion.PDF_TO_LONG_IMAGE))
                    val encrypted = conversions.encrypt(book("pdf"), "test123")
                    pass("encrypt", encrypted)
                    pass("decrypt", conversions.decrypt(book("pdf").copy(filePath = encrypted.file.path), "test123"))
                    pass("watermark", conversions.watermark(book("pdf"), "CRAFT TEST"))
                    pass("watermark-cjk", conversions.watermark(book("pdf"), "内部资料测试"))
                    pass("merge", conversions.merge(listOf(book("pdf"), book("pdf", "B"))))
                    val extracted = conversions.extract(book("pdf"), "1")
                    pass("extract", extracted)
                    val extractedText = CraftDocumentTools.text(applicationContext, extracted.file)
                    check("page 1" in extractedText && "page 2" !in extractedText) { "Extract returned the wrong page" }
                    pass("rotate", conversions.rotate(book("pdf")))
                    val png = withContext(Dispatchers.IO) {
                        val bitmap = android.graphics.Bitmap.createBitmap(300, 100, android.graphics.Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(bitmap)
                        val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLUE; strokeWidth = 5f }
                        canvas.drawLine(10f, 80f, 280f, 20f, paint)
                        val output = java.io.ByteArrayOutputStream()
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
                    }
                    pass("signature", conversions.sign(book("pdf"), listOf(PdfStamp.Mark(0, .1f, .1f, .3f, .1f, png))))
                    val image = File(cacheDir, "craft-test.png").apply { writeBytes(png) }
                    pass("images-pdf", conversions.imagesFromFiles(listOf(image), "Craft-image-tool"))
                    val preview = androidx.lifecycle.ViewModelProvider(this@CraftToolsBenchActivity,
                        com.tools123.epubreader.ui.sign.PdfSignViewModel.factory(applicationContext))[com.tools123.epubreader.ui.sign.PdfSignViewModel::class.java]
                    val pdf = File(root, "Craft-A.pdf")
                    try {
                        preview.load(com.tools123.epubreader.data.library.DeviceFile(pdf.path, pdf.name, pdf.length(), 0L, root.path,
                            com.tools123.epubreader.data.document.BookFormat.PDF, pdf.path, android.net.Uri.fromFile(pdf).toString()))
                        val ready = withTimeout(60_000) { preview.state.first { !it.loading } }
                        check(ready.blocked == null && ready.pageCount == 3) { "Signature preview could not open" }
                        preview.setVisible(0, 1, 1000)
                        val drawn = withTimeout(60_000) { preview.state.first { it.pages.containsKey(0) && it.pages.containsKey(1) } }
                        withContext(Dispatchers.IO) {
                            File(getExternalFilesDir(null), "craft-sign-preview.png").outputStream().use {
                                check(drawn.pages.getValue(0).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                            }
                        }
                        Log.i("CraftToolsTest", "PASS signature-preview pages=${drawn.pageCount}")
                    } finally { preview.release() }
                    status = "ALL TOOLS PASS"
                    Log.i("CraftToolsTest", status)
                } catch (e: Exception) { status = "FAIL ${e.message}"; Log.e("CraftToolsTest", status, e) }
            }
        }
    }
}
