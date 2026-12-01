package com.tools123.epubreader.data.prefs

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppAppearance { SYSTEM, LIGHT, DARK }

/** How a PDF page is painted. A document is not a book: it has no reader theme of its own, so by
 *  default it takes the app's appearance and can be overridden here without touching EPUB style. */
enum class PdfPaper { FOLLOW_APP, WHITE, PAPER, DARK }

class AppearanceSettings(context: Context) {
    private val prefs = context.getSharedPreferences("app_appearance", Context.MODE_PRIVATE)
    private val selection = MutableStateFlow(
        AppAppearance.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: AppAppearance.SYSTEM
    )
    val mode = selection.asStateFlow()

    private val paper = MutableStateFlow(
        PdfPaper.entries.firstOrNull { it.name == prefs.getString("pdf_paper", null) } ?: PdfPaper.FOLLOW_APP
    )
    val pdfPaper = paper.asStateFlow()

    private val scanNegative = MutableStateFlow(prefs.getBoolean("pdf_scan_negative", false))
    val pdfScanNegative = scanNegative.asStateFlow()

    fun selectPdfScanNegative(enabled: Boolean) {
        prefs.edit().putBoolean("pdf_scan_negative", enabled).apply()
        scanNegative.value = enabled
    }

    fun select(mode: AppAppearance) {
        prefs.edit().putString("mode", mode.name).apply()
        selection.value = mode
    }

    fun selectPdfPaper(value: PdfPaper) {
        prefs.edit().putString("pdf_paper", value.name).apply()
        paper.value = value
    }
}
