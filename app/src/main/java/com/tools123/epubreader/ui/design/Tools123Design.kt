package com.tools123.epubreader.ui.design

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The shape ramp the whole app shares. It is one step tighter than Material's defaults: cards and tiles
 * sit close enough together that a large radius reads as balloon-like, so the card radius stops at 16dp
 * and only sheets go wider.
 */
val Tools123Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

/**
 * Spacing and size tokens, measured off the reference reader at 480dpi and converted to dp. The gutter
 * is 16dp, rows breathe 12dp apart, and every bar is under 64dp so a phone hand can reach across it.
 */
@Immutable
data class Tools123Metrics(
    val gutter: Dp = 16.dp,
    val gap: Dp = 12.dp,
    val gapTight: Dp = 8.dp,
    val gapWide: Dp = 20.dp,
    val topBar: Dp = 58.dp,
    val bottomBar: Dp = 62.dp,
    val rowMin: Dp = 62.dp,
    val rowTall: Dp = 76.dp,
    val tile: Dp = 44.dp,
    val touch: Dp = 48.dp,
    val touchWide: Dp = 48.dp,
    val fab: Dp = 52.dp,
    val iconSm: Dp = 18.dp,
    val icon: Dp = 22.dp,
    val iconLg: Dp = 26.dp,
    val iconXl: Dp = 32.dp,
    val hairline: Dp = 1.dp,
    val sheetHandle: Dp = 34.dp,
)

val LocalMetrics = staticCompositionLocalOf { Tools123Metrics() }

/** Corner radii that components reach for by role rather than by number. */
@Immutable
data class Tools123Radius(
    val card: Shape = RoundedCornerShape(16.dp),
    val tile: Shape = RoundedCornerShape(14.dp),
    val chip: Shape = RoundedCornerShape(9.dp),
    val field: Shape = RoundedCornerShape(12.dp),
    val sheet: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    val dialog: Shape = RoundedCornerShape(20.dp),
    val pill: Shape = CircleShape,
    val badge: Shape = RoundedCornerShape(6.dp),
)

val LocalRadius = staticCompositionLocalOf { Tools123Radius() }

/**
 * The depth ladder. The reference reader gets its layering from paint, not shadow — page, then tile,
 * then bar, then sheet — so the app keeps elevation near zero and names the step it wants instead.
 */
@Immutable
enum class SurfaceLevel { Flat, Raised, Bar, Sheet }

@Composable
fun designMetrics(): Tools123Metrics = LocalMetrics.current

@Composable
fun designRadius(): Tools123Radius = LocalRadius.current
