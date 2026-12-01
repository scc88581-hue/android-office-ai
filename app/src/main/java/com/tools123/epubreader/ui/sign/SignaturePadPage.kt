package com.tools123.epubreader.ui.sign

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123OutlineButton
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A signature the reader drew: PNG bytes with alpha, and the height over width of the drawing. */
data class SignatureInk(val png: ByteArray, val aspect: Float)

/**
 * The white board a signature is written on.
 *
 * Ink is kept as points rather than as a picture, so the same strokes can be drawn on screen and rebuilt
 * into the PNG that goes into the PDF, and so undo and clear are list operations.
 */
@Composable
fun SignaturePadPage(
    onCancel: () -> Unit,
    onConfirm: (SignatureInk) -> Unit,
) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val live = remember { mutableStateListOf<Offset>() }
    val inkStroke = INK_STROKE_DP.dp
    // The PNG has to be built outside the draw scope, so the stroke is measured once here.
    val strokePx = with(LocalDensity.current) { inkStroke.toPx() }

    BackHandler(onBack = onCancel)

    val m = designMetrics()
    Tools123Page(
        topBar = {
            Tools123TopBar(
                title = stringResource(R.string.tools_sign_pad_title),
                leadingContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.arrowBack,
                        description = stringResource(R.string.action_back),
                        onClick = onCancel,
                    )
                },
                actionContent = {
                    Tools123IconAction(
                        icon = Tools123Icons.undo,
                        description = stringResource(R.string.tools_sign_undo),
                        onClick = {
                            if (live.isNotEmpty()) live.clear() else if (strokes.isNotEmpty()) {
                                strokes.removeAt(strokes.size - 1)
                            }
                        },
                        enabled = strokes.isNotEmpty() || live.isNotEmpty(),
                    )
                    Tools123IconAction(
                        icon = Tools123Icons.trash,
                        description = stringResource(R.string.action_clear),
                        onClick = {
                            strokes.clear()
                            live.clear()
                        },
                        enabled = strokes.isNotEmpty() || live.isNotEmpty(),
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
            )
        },
        bottomBar = {
            Tools123CommandBar(arrangement = Arrangement.spacedBy(m.gap)) {
                Tools123OutlineButton(
                    label = stringResource(R.string.action_cancel),
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    height = 46.dp,
                )
                Tools123Button(
                    label = stringResource(R.string.tools_sign_done),
                    onClick = {
                        val ink = exportInk(strokes.toList(), strokePx)
                        if (ink != null) onConfirm(ink)
                    },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    icon = Tools123Icons.check,
                    height = 46.dp,
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = m.gutter, vertical = m.gapTight),
        ) {
            Text(
                stringResource(R.string.tools_sign_pad_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // A white board in every theme: a signature is ink on paper. The PNG keeps its background
            // transparent, so the page underneath stays visible once the mark is placed.
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(designRadius().card)
                    .background(Color.White, designRadius().card)
                    .pointerInput(strokes, live) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            live.add(down.position)
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { change ->
                                    if (change.pressed && change.positionChanged()) {
                                        live.add(change.position)
                                        change.consume()
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            if (live.isNotEmpty()) {
                                strokes.add(live.toList())
                                live.clear()
                            }
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    strokes.forEach { stroke -> drawInk(stroke, inkStroke) }
                    drawInk(live, inkStroke)
                }
            }
        }
    }
}

private const val INK_STROKE_DP = 9

/** The board is white paper, so the ink is plain black whatever the theme asks for. */
private val inkColor = Color.Black

private fun DrawScope.drawInk(points: List<Offset>, stroke: Dp) {
    if (points.isEmpty()) return
    val width = stroke.toPx()
    if (points.size == 1) {
        drawCircle(inkColor, radius = width / 2f, center = points.first())
        return
    }
    val path = Path()
    path.moveTo(points.first().x, points.first().y)
    points.drop(1).forEach { path.lineTo(it.x, it.y) }
    drawPath(path, inkColor, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * The strokes as a PNG no bigger than the drawing itself, so the PDF carries a small image that sits on
 * the page with nothing behind it. A drawing wider than the cap is scaled down rather than clipped.
 */
internal fun exportInk(strokes: List<List<Offset>>, strokePx: Float): SignatureInk? {
    val drawn = strokes.filter { it.isNotEmpty() }
    if (drawn.isEmpty()) return null
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    drawn.forEach { stroke ->
        stroke.forEach { point ->
            minX = min(minX, point.x)
            minY = min(minY, point.y)
            maxX = max(maxX, point.x)
            maxY = max(maxY, point.y)
        }
    }
    val pad = strokePx * 0.75f + 4f
    val drawWidth = maxX - minX + pad * 2f
    val drawHeight = maxY - minY + pad * 2f
    if (drawWidth < 1f || drawHeight < 1f) return null
    val scale = min(1f, MAX_EXPORT_PX / max(drawWidth, drawHeight))
    val width = ceil(drawWidth * scale).toInt().coerceAtLeast(8)
    val height = ceil(drawHeight * scale).toInt().coerceAtLeast(8)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.translate(pad * scale, pad * scale)
    val inkWidth = (strokePx * scale).coerceAtLeast(1f)
    val paint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = inkWidth
        color = android.graphics.Color.BLACK
    }
    drawn.forEach { stroke ->
        if (stroke.size == 1) {
            val point = stroke.first()
            canvas.drawCircle(
                (point.x - minX) * scale,
                (point.y - minY) * scale,
                inkWidth / 2f,
                paint,
            )
        } else {
            val path = android.graphics.Path()
            path.moveTo((stroke.first().x - minX) * scale, (stroke.first().y - minY) * scale)
            stroke.drop(1).forEach { path.lineTo((it.x - minX) * scale, (it.y - minY) * scale) }
            canvas.drawPath(path, paint)
        }
    }
    val output = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
    bitmap.recycle()
    return SignatureInk(output.toByteArray(), height.toFloat() / width.toFloat())
}

/** Wider than this, a signature on the pad gains no detail in the PDF and costs memory to carry. */
private const val MAX_EXPORT_PX = 1600f
