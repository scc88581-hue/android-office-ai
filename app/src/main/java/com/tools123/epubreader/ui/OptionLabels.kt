package com.tools123.epubreader.ui

import androidx.annotation.StringRes
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.data.prefs.TextColorOption
import com.tools123.epubreader.data.prefs.TranslationMode

@get:StringRes
val TranslationMode.labelRes: Int
    get() = when (this) {
        TranslationMode.PARALLEL -> R.string.mode_parallel
        TranslationMode.ORIGINAL -> R.string.mode_original
        TranslationMode.TRANSLATION -> R.string.mode_translation
    }

@get:StringRes
val TranslationMode.shortLabel: Int
    get() = when (this) {
        TranslationMode.PARALLEL -> R.string.mode_parallel_short
        TranslationMode.ORIGINAL -> R.string.mode_original_short
        TranslationMode.TRANSLATION -> R.string.mode_translation_short
    }

@get:StringRes
val ReaderTheme.labelRes: Int
    get() = when (this) {
        ReaderTheme.WHITE -> R.string.reader_theme_white
        ReaderTheme.PAPER -> R.string.reader_theme_paper
        ReaderTheme.DARK -> R.string.reader_theme_dark
        ReaderTheme.KINDLE -> R.string.reader_theme_kindle
    }

@get:StringRes
val TextColorOption.labelRes: Int
    get() = when (this) {
        TextColorOption.THEME -> R.string.text_color_theme
        TextColorOption.BLACK -> R.string.text_color_black
        TextColorOption.GREY -> R.string.text_color_grey
        TextColorOption.BROWN -> R.string.text_color_brown
        TextColorOption.WHITE -> R.string.text_color_white
    }
