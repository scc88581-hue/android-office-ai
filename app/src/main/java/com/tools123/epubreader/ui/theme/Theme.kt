package com.tools123.epubreader.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.prefs.AppAppearance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.tools123.epubreader.ui.design.Tools123Shapes
import com.tools123.epubreader.ui.design.rememberTools123Indication
import kotlin.math.pow

/**
 * The app's own palette, in the same ink / cream / coral family the launcher mark uses
 * (`res/values/colors.xml`). Everything here is a plain hex value so the unit test can feed it to
 * `ReaderColors.contrastRatio`, which speaks hex.
 *
 * The reference point for this rewrite is a paper-and-ink identity with one accent: a neutral white
 * light theme, a deep neutral dark theme, and coral carrying every selected state, the FAB and the
 * filter chips. Contrast targets: body text >= 4.5:1, large text and UI graphics >= 3:1.
 *
 * The surface ladder is deliberately one small step at a time (about 4 lightness points), the way the
 * reference PDF reader stacks `#141515 / #1B1D20 / #232528 / #2B2E32`: a card, a bar and a chip on top
 * of each other should read as stacked paper, not as four different hues.
 */
object AppPalette {
    // Light (paper)
    const val LIGHT_BG = "#FFFFFF"
    const val LIGHT_SURFACE = "#FFFFFF"
    const val LIGHT_SURFACE_CONTAINER = "#F4F4F4"
    const val LIGHT_SURFACE_CONTAINER_HIGH = "#EEEEEE"
    const val LIGHT_SURFACE_CONTAINER_HIGHEST = "#E7E7E7"
    const val LIGHT_SURFACE_VARIANT = "#EBEBEB"
    const val LIGHT_ON_SURFACE = "#161C24"
    const val LIGHT_ON_SURFACE_VARIANT = "#59616D"
    const val LIGHT_PRIMARY = "#AE4720"
    const val LIGHT_ON_PRIMARY = "#FFF6F0"
    const val LIGHT_PRIMARY_CONTAINER = "#F7DFCF"
    const val LIGHT_ON_PRIMARY_CONTAINER = "#42180A"
    const val LIGHT_SECONDARY_CONTAINER = "#ECECEC"
    const val LIGHT_ON_SECONDARY_CONTAINER = "#2C2418"
    const val LIGHT_OUTLINE = "#6A7280"
    const val LIGHT_OUTLINE_VARIANT = "#D5D5D5"

    // Dark (ink)
    const val DARK_BG = "#121316"
    const val DARK_SURFACE = "#17191C"
    const val DARK_SURFACE_CONTAINER = "#1C1F23"
    const val DARK_SURFACE_CONTAINER_HIGH = "#23262B"
    const val DARK_SURFACE_CONTAINER_HIGHEST = "#2A2E34"
    const val DARK_SURFACE_VARIANT = "#2E333A"
    const val DARK_ON_SURFACE = "#BDB9B3"
    const val DARK_ON_SURFACE_VARIANT = "#9B9B9D"
    const val DARK_PRIMARY = "#F2784B"
    const val DARK_ON_PRIMARY = "#2B1206"
    const val DARK_PRIMARY_CONTAINER = "#5A2716"
    const val DARK_ON_PRIMARY_CONTAINER = "#D0AF9E"
    const val DARK_SECONDARY_CONTAINER = "#3A3428"
    const val DARK_ON_SECONDARY_CONTAINER = "#C3B9AA"
    const val DARK_OUTLINE = "#79818C"
    const val DARK_OUTLINE_VARIANT = "#343941"

    /**
     * The plate a coloured tool mark sits on. The marks were drawn for a light ground — their darkest
     * fills are ink and deep red — so the plate stays paper in both themes, and only its tone changes:
     * a light paper chip in the light theme, the deeper back page `#E8DFCA` in the ink theme.
     */
    const val TOOL_PLATE_LIGHT = "#F1EADC"
    const val TOOL_PLATE_DARK = "#E8DFCA"

    fun hexToColor(hex: String): Color = Color(0xFF000000 or hex.removePrefix("#").toLong(16))
}

private val PaperColors = lightColorScheme(
    primary = Color(0xFFAE4720),
    onPrimary = Color(0xFFFFF6F0),
    primaryContainer = Color(0xFFF7DFCF),
    onPrimaryContainer = Color(0xFF42180A),
    secondary = Color(0xFF6B5D4C),
    onSecondary = Color(0xFFFFF8F2),
    secondaryContainer = Color(0xFFECECEC),
    onSecondaryContainer = Color(0xFF2C2418),
    tertiary = Color(0xFFAE4720),
    onTertiary = Color(0xFFFFF6F0),
    tertiaryContainer = Color(0xFFF7DFCF),
    onTertiaryContainer = Color(0xFF42180A),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF161C24),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF161C24),
    surfaceVariant = Color(0xFFEBEBEB),
    onSurfaceVariant = Color(0xFF59616D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9F9F9),
    surfaceContainer = Color(0xFFF4F4F4),
    surfaceContainerHigh = Color(0xFFEEEEEE),
    surfaceContainerHighest = Color(0xFFE7E7E7),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDDDDDD),
    inverseSurface = Color(0xFF2C3138),
    inverseOnSurface = Color(0xFFF2EFE8),
    outline = Color(0xFF6A7280),
    outlineVariant = Color(0xFFD5D5D5),
    inversePrimary = Color(0xFFF2784B),
    scrim = Color(0xFF000000),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFF8F7),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)
private val InkColors = darkColorScheme(
    primary = Color(0xFFF2784B),
    onPrimary = Color(0xFF2B1206),
    primaryContainer = Color(0xFF5A2716),
    onPrimaryContainer = AppPalette.hexToColor(AppPalette.DARK_ON_PRIMARY_CONTAINER),
    secondary = Color(0xFFCBB89F),
    onSecondary = Color(0xFF33291D),
    secondaryContainer = Color(0xFF3A3428),
    onSecondaryContainer = AppPalette.hexToColor(AppPalette.DARK_ON_SECONDARY_CONTAINER),
    tertiary = Color(0xFFF2784B),
    onTertiary = Color(0xFF2B1206),
    tertiaryContainer = Color(0xFF5A2716),
    onTertiaryContainer = AppPalette.hexToColor(AppPalette.DARK_ON_PRIMARY_CONTAINER),
    background = Color(0xFF121316),
    onBackground = AppPalette.hexToColor(AppPalette.DARK_ON_SURFACE),
    surface = Color(0xFF17191C),
    onSurface = AppPalette.hexToColor(AppPalette.DARK_ON_SURFACE),
    surfaceVariant = Color(0xFF2E333A),
    onSurfaceVariant = AppPalette.hexToColor(AppPalette.DARK_ON_SURFACE_VARIANT),
    surfaceContainerLowest = Color(0xFF0D0E10),
    surfaceContainerLow = Color(0xFF15171A),
    surfaceContainer = Color(0xFF1C1F23),
    surfaceContainerHigh = Color(0xFF23262B),
    surfaceContainerHighest = Color(0xFF2A2E34),
    surfaceBright = Color(0xFF3A3F47),
    surfaceDim = Color(0xFF0D0E10),
    inverseSurface = AppPalette.hexToColor(AppPalette.DARK_ON_SURFACE),
    inverseOnSurface = Color(0xFF1A1E23),
    outline = Color(0xFF79818C),
    outlineVariant = Color(0xFF343941),
    inversePrimary = Color(0xFFAE4720),
    scrim = Color(0xFF000000),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

/**
 * One type scale for the whole app. Sizes follow the reference reader's measured steps: a 22sp wordmark
 * and sheet titles, 19sp section heads, 17sp for a selected tab or a row title, 15sp body, 12sp meta.
 * Screens pick these through `MaterialTheme.typography` instead of spelling out `.sp` values.
 */
private val Tools123Typography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 26.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyLarge = TextStyle(fontSize = 15.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

@Composable
fun Tools123ReaderTheme(
    content: @Composable () -> Unit,
) {
    val mode = Tools123ReaderApp.instance.container.appearance.mode.collectAsState().value
    val scheme = when (mode) {
        AppAppearance.SYSTEM -> if (isSystemInDarkTheme()) InkColors else PaperColors
        AppAppearance.LIGHT -> PaperColors
        AppAppearance.DARK -> InkColors
    }
    CompositionLocalProvider(
        LocalIndication provides rememberTools123Indication(scheme.onSurfaceVariant),
        androidx.compose.material3.LocalContentColor provides scheme.onSurface,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Tools123Typography,
            shapes = Tools123Shapes,
            content = content,
        )
    }
}

/**
 * The paper plate under a coloured tool mark, chosen from the active scheme rather than from the
 * system flag, so a manual theme override would still pick the right tone.
 */
@Composable
fun toolPlateColor(): Color {
    val dark = MaterialTheme.colorScheme.background.luminanceValue() < 0.5f
    return if (dark) AppPalette.hexToColor(AppPalette.TOOL_PLATE_DARK)
    else AppPalette.hexToColor(AppPalette.TOOL_PLATE_LIGHT)
}

/** True when the active scheme is the ink one, used by components that need the ladder by name. */
@Composable
fun inkScheme(): Boolean = MaterialTheme.colorScheme.background.luminanceValue() < 0.5f

/** WCAG relative luminance of a colour, the same formula `ReaderColors.relativeLuminance` uses for hex. */
internal fun Color.luminanceValue(): Float {
    fun lin(channel: Float): Float =
        if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)
    return 0.2126f * lin(red) + 0.7152f * lin(green) + 0.0722f * lin(blue)
}

