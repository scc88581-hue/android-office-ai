package com.tools123.epubreader.ui.theme

import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TextColorOption
import kotlin.math.pow
import kotlin.math.roundToInt

data class ResolvedColors(val bg: String, val fg: String, val trBg: String, val link: String)

object ReaderColors {

    const val MIN_CONTRAST: Double = 4.5

    internal val palette: Map<ReaderTheme, Pair<String, String>> = mapOf(
        ReaderTheme.WHITE to Pair("#ffffff", "#1a1a1a"),
        ReaderTheme.PAPER to Pair("#fdf6e3", "#2b2b2b"),
        ReaderTheme.DARK to Pair("#202020", "#a6a6a6"),
        ReaderTheme.KINDLE to Pair("#121212", "#e8e2d0"),
    )

    fun resolve(style: ReadingStyle): ResolvedColors {
        val base = palette.getValue(style.theme)
        val factor = style.brightness.coerceIn(0.4f, 1f)
        val night = style.theme == ReaderTheme.DARK
        val paperFactor = if (night) .65f + .35f * factor else factor
        val bg = darken(base.first, paperFactor)
        val preferred = when {
            night && style.textColor in setOf(TextColorOption.THEME, TextColorOption.WHITE) ->
                darken(if (style.textColor == TextColorOption.WHITE) "#b0b0b0" else base.second, .75f + .25f * factor)
            style.textColor == TextColorOption.THEME -> base.second
            isLegible(bg, textColorHex(style.textColor)) -> textColorHex(style.textColor)
            else -> base.second
        }
        val fg = if (isLegible(bg, preferred)) preferred else listOf("#000000", "#ffffff").maxBy { contrastRatio(bg, it) }
        val blues = listOf("#42647a", "#819bab")
        val link = blues.firstOrNull { contrastRatio(bg, it) >= 4.5 } ?: fg
        return ResolvedColors(
            bg = bg,
            fg = fg,
            link = link,
            trBg = translationPaper(bg, preferred),
        )
    }

    private fun translationPaper(paper: String, ink: String): String {
        fun channel(offset: Int): Int {
            val background = paper.substring(offset, offset + 2).toInt(16)
            val foreground = ink.substring(offset, offset + 2).toInt(16)
            return (background + (foreground - background) * 0.03).roundToInt()
        }
        return "#%02x%02x%02x".format(channel(1), channel(3), channel(5))
    }

    fun isLegible(bgHex: String, fgHex: String): Boolean =
        contrastRatio(bgHex, fgHex) >= MIN_CONTRAST

    fun contrastRatio(bgHex: String, fgHex: String): Double {
        val first = relativeLuminance(bgHex)
        val second = relativeLuminance(fgHex)
        val lighter = maxOf(first, second)
        val darker = minOf(first, second)
        return (lighter + 0.05) / (darker + 0.05)
    }

    internal fun relativeLuminance(hex: String): Double {
        val clean = hex.removePrefix("#")
        require(clean.length == 6) { "Expected #RRGGBB but got '$hex'" }
        fun channel(index: Int): Double {
            val srgb = clean.substring(index, index + 2).toInt(16) / 255.0
            return if (srgb <= 0.03928) srgb / 12.92
            else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(0) + 0.7152 * channel(2) + 0.0722 * channel(4)
    }

    fun textColorHex(option: TextColorOption): String = when (option) {
        TextColorOption.THEME -> throw IllegalArgumentException(
            "TextColorOption.THEME is not a concrete color preset",
        )
        TextColorOption.BLACK -> "#000000"
        TextColorOption.GREY -> "#37474f"
        TextColorOption.BROWN -> "#4e342e"
        TextColorOption.WHITE -> "#f5f5f5"
    }

    fun darken(hex: String, factor: Float): String {
        val clean = hex.removePrefix("#")
        require(clean.length == 6) { "Expected #RRGGBB but got '$hex'" }
        fun channel(index: Int): Int {
            val value = clean.substring(index, index + 2).toInt(16)
            return (value * factor).roundToInt().coerceIn(0, 255)
        }
        return "#%02x%02x%02x".format(channel(0), channel(2), channel(4))
    }
}
