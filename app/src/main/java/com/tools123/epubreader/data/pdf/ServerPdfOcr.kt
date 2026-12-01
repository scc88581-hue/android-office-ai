package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import com.tools123.epubreader.R
import com.tools123.epubreader.billing.DocumentAccess
import com.tools123.epubreader.data.ocr.DocumentOcr
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal object ServerPdfOcr {

    suspend fun recognize(context: Context, bitmap: Bitmap): List<DocumentOcr.PdfLine> {
        val bytes = java.io.ByteArrayOutputStream()
        for (quality in listOf(86, 65, 40, 20)) {
            bytes.reset()
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, bytes))
            if (bytes.size() <= 500000) break
        }
        require(bytes.size() <= 500000) { context.getString(R.string.pdf_ocr_remote_error) }
        val rows = com.tools123.epubreader.net.DocumentTasks.run(DocumentAccess.get(context), "ocr",
            bytes.toByteArray().toRequestBody("image/jpeg".toMediaType())).getJSONArray("lines")
        return List(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            val rect = android.graphics.RectF(row.getInt(0).toFloat(), row.getInt(1).toFloat(),
                row.getInt(2).toFloat(), row.getInt(3).toFloat())
            require(rect.intersect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()))
            DocumentOcr.PdfLine(rect, row.getString(4))
        }
    }
}
