package com.tools123.epubreader.ui.theme

import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TextColorOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderColorsTest {

    @Test
    fun all_themes_keep_body_and_link_text_legible_after_dimming() {
        for (theme in ReaderTheme.entries) for (step in 8..20) for (color in TextColorOption.entries) {
            val colors = ReaderColors.resolve(ReadingStyle(theme = theme, brightness = step / 20f, textColor = color))
            assertTrue(ReaderColors.isLegible(colors.bg, colors.fg))
            assertTrue(ReaderColors.isLegible(colors.bg, colors.link))
        }
    }

    @Test
    fun paper_theme_defaults() {
        val colors = ReaderColors.resolve(ReadingStyle())
        assertEquals("#fdf6e3", colors.bg)
        assertEquals("#2b2b2b", colors.fg)
        assertEquals("#f7f0dd", colors.trBg)
    }

    @Test
    fun brightness_darkens_background_and_translation_block() {
        val colors = ReaderColors.resolve(ReadingStyle(brightness = 0.5f))
        assertEquals("#7f7b72", colors.bg)
        assertEquals("#7c7970", colors.trBg)
    }

    @Test
    fun explicit_text_color_overrides_theme() {
        val colors = ReaderColors.resolve(ReadingStyle(textColor = TextColorOption.BLACK))
        assertEquals("#000000", colors.fg)
    }

    @Test
    fun illegible_preset_falls_back_to_theme_foreground() {
        val colors = ReaderColors.resolve(ReadingStyle(textColor = TextColorOption.WHITE))
        assertEquals("#fdf6e3", colors.bg)
        assertEquals("#2b2b2b", colors.fg)
    }

    @Test
    fun white_preset_is_illegible_on_paper_and_legible_on_dark() {
        assertFalse(ReaderColors.isLegible("#fdf6e3", "#f5f5f5"))
        assertTrue(ReaderColors.isLegible("#16181c", "#f5f5f5"))
    }

    @Test
    fun theme_foreground_is_legible_on_paper() {
        assertTrue(ReaderColors.isLegible("#fdf6e3", "#2b2b2b"))
    }

    @Test
    fun grey_preset_is_illegible_on_dark_theme() {
        assertFalse(ReaderColors.isLegible("#16181c", "#37474f"))
    }

    @Test
    fun contrast_ratio_matches_wcag_reference_points() {
        assertEquals(21.0, ReaderColors.contrastRatio("#000000", "#ffffff"), 0.01)
        assertEquals(1.0, ReaderColors.contrastRatio("#ffffff", "#ffffff"), 0.01)
    }

    @Test
    fun brightness_is_clamped() {
        val dark = ReaderColors.resolve(ReadingStyle(brightness = 0.01f))
        assertEquals("#65625b", dark.bg)
        assertEquals("#63605a", dark.trBg)
        val full = ReaderColors.resolve(ReadingStyle(brightness = 5f))
        assertEquals("#fdf6e3", full.bg)
    }

    @Test
    fun text_color_presets_are_stable() {
        assertEquals("#000000", ReaderColors.textColorHex(TextColorOption.BLACK))
        assertEquals("#37474f", ReaderColors.textColorHex(TextColorOption.GREY))
        assertEquals("#4e342e", ReaderColors.textColorHex(TextColorOption.BROWN))
        assertEquals("#f5f5f5", ReaderColors.textColorHex(TextColorOption.WHITE))
    }

    @Test
    fun theme_option_is_not_a_concrete_preset() {
        assertThrows(IllegalArgumentException::class.java) {
            ReaderColors.textColorHex(TextColorOption.THEME)
        }
    }

    @Test
    fun theme_option_resolves_to_the_theme_foreground() {
        assertEquals(
            "#1a1a1a",
            ReaderColors.resolve(ReadingStyle(theme = ReaderTheme.WHITE)).fg,
        )
        assertEquals(
            "#2b2b2b",
            ReaderColors.resolve(ReadingStyle(theme = ReaderTheme.PAPER)).fg,
        )
        assertEquals(
            "#a6a6a6",
            ReaderColors.resolve(ReadingStyle(theme = ReaderTheme.DARK)).fg,
        )
    }

    @Test
    fun dark_theme_with_white_text_preset() {
        val colors = ReaderColors.resolve(
            ReadingStyle(theme = ReaderTheme.DARK, textColor = TextColorOption.WHITE),
        )
        assertEquals("#202020", colors.bg)
        assertEquals("#b0b0b0", colors.fg)
        assertEquals("#242424", colors.trBg)
    }

    @Test
    fun dark_theme_at_half_brightness() {
        val colors = ReaderColors.resolve(ReadingStyle(theme = ReaderTheme.DARK, brightness = 0.5f))
        assertEquals("#1a1a1a", colors.bg)
        assertEquals("#1e1e1e", colors.trBg)
    }

    @Test
    fun kindle_night_theme_uses_warm_low_glare_colors() {
        val colors = ReaderColors.resolve(ReadingStyle(theme = ReaderTheme.KINDLE))
        assertEquals("#121212", colors.bg)
        assertEquals("#e8e2d0", colors.fg)
        assertTrue(ReaderColors.isLegible(colors.bg, colors.fg))
    }

    @Test
    fun darken_accepts_uppercase_and_rejects_malformed_input() {
        assertEquals("#fdf6e3", ReaderColors.darken("#FDF6E3", 1f))
        assertThrows(IllegalArgumentException::class.java) {
            ReaderColors.darken("#FFF", 1f)
        }
    }

    @Test
    fun full_brightness_is_a_no_op() {
        assertEquals("#fdf6e3", ReaderColors.darken("#fdf6e3", 1f))
        val colors = ReaderColors.resolve(ReadingStyle(brightness = 1f))
        assertEquals("#fdf6e3", colors.bg)
        assertEquals("#f7f0dd", colors.trBg)
    }
}
