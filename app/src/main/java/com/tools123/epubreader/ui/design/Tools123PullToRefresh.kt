package com.tools123.epubreader.ui.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Pull to refresh with the app's own plate instead of Material's spinner-and-swoosh. The gesture engine
 * is the plumbing underneath (`PullToRefreshBox`) - its rubber-banding, threshold and cancel handling
 * are what make a pull feel right, and the shelf list already scrolls through it. Only the indicator is
 * redrawn: a 34dp paper plate with a hairline rim, whose accent arc winds up as the finger travels and
 * keeps spinning while the scan runs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tools123PullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val ptr = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        state = ptr,
        indicator = {
            Tools123PtrIndicator(
                state = ptr,
                refreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
    ) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tools123PtrIndicator(state: PullToRefreshState, refreshing: Boolean, modifier: Modifier = Modifier) {
    val m = designMetrics()
    val density = LocalDensity.current
    val fraction = state.distanceFraction
    val distance by animateFloatAsState(
        targetValue = if (refreshing) 1f else fraction,
        animationSpec = tween(120, easing = LinearEasing),
        label = "ptrDistance",
    )
    val up = refreshing || fraction > 0.001f
    val onScreen by animateFloatAsState(
        targetValue = if (up) 1f else 0f,
        animationSpec = tween(if (up) 120 else 180),
        label = "ptrPresence",
    )
    val spin = rememberInfiniteTransition(label = "ptrSpin")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween<Float>(760, easing = LinearEasing)),
        label = "ptrAngle",
    )
    val plate = 34.dp
    // Start hidden above the top edge, land 14dp under it once the pull starts or a scan begins.
    val restY = with(density) { (-plate - 10.dp).toPx() }
    val shownY = with(density) { 14.dp.toPx() }
    val plateFill = MaterialTheme.colorScheme.surfaceContainerHigh
    val rim = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .offset { IntOffset(0, (restY + (shownY - restY) * onScreen).roundToInt()) }
            .alpha(onScreen)
            .size(plate)
            .clip(CircleShape)
            .background(plateFill)
            .border(m.hairline, rim, CircleShape)
            .drawBehind {
                val stroke = 2.6.dp.toPx()
                // drawArc speaks in a top-left corner and a size, not a centre, so the ring is inset by
                // half its own stroke to sit inside the plate.
                val inset = Offset(stroke, stroke)
                val arcSize = Size(size.width - stroke * 2f, size.height - stroke * 2f)
                if (refreshing) {
                    drawArc(
                        color = accent,
                        startAngle = angle,
                        sweepAngle = 280f,
                        useCenter = false,
                        topLeft = inset,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                } else if (distance > 0.01f) {
                    // The arc winds up with the pull; past the threshold it takes the accent, so
                    // releasing into a scan is visible before the finger leaves the glass.
                    drawArc(
                        color = if (fraction >= 1f) accent else ink,
                        startAngle = -90f,
                        sweepAngle = 300f * distance.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = inset,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {}
}
