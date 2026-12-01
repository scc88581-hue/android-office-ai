package com.tools123.epubreader.ui.shelf

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.repo.BookTask
import com.tools123.epubreader.ui.design.Tools123CountBadge
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Motion
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.tools123Press
import com.tools123.epubreader.ui.design.designRadius

/**
 * The whole-book translation state of one file, drawn where the translate icon used to be.
 *
 * While the run goes on the ring is the percentage and the middle holds “translated/total” paragraphs;
 * once every paragraph has an answer the ring closes and a tick takes the numbers.
 */
@Composable
fun TaskRingBadge(
    task: BookTask,
    modifier: Modifier = Modifier,
    diameter: Dp = 40.dp,
) {
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val stroke = (diameter * 0.11f).coerceIn(2.dp, 3.5.dp)
    val fraction = if (task.complete) 1f else ShelfMapping.progressFraction(task.done, task.total)
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val line = stroke.toPx()
            val arc = Size(size.width - line, size.height - line)
            val at = Offset(line / 2f, line / 2f)
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = at,
                size = arc,
                style = Stroke(width = line),
            )
            if (fraction > 0f) {
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = at,
                    size = arc,
                    style = Stroke(width = line, cap = StrokeCap.Round),
                )
            }
        }
        if (task.complete) {
            Icon(
                painter = painterResource(Tools123Icons.check),
                contentDescription = stringResource(R.string.shelf_task_done),
                modifier = Modifier.size(diameter * 0.52f),
                tint = accent,
            )
        } else {
            val label = "${task.done}/${task.total}"
            val glyphs = when {
                label.length <= 5 -> 11.sp
                label.length <= 7 -> 9.sp
                else -> 7.sp
            }
            Text(
                text = label,
                maxLines = 1,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = glyphs, lineHeight = glyphs),
                color = accent,
            )
        }
    }
}

/**
 * The shelf's way into the task list. The mark is the same bare 48dp icon action as the rest of the
 * top bar — the old pill read as a different, heavier control beside four identical icons — and the
 * live state moves into a small badge pinned to the mark's corner.
 */
@Composable
fun TaskListEntry(
    tasks: Collection<BookTask>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val m = com.tools123.epubreader.ui.design.designMetrics()
    val interaction = remember { MutableInteractionSource() }
    val running = tasks.count { it.running || it.queued || it.foregroundPaused }
    val finished = tasks.count { it.complete }
    val busy = running > 0
    val entryLabel = stringResource(R.string.shelf_task_entry)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.88f)
            .size(maxOf(m.touch, 48.dp))
            .clip(androidx.compose.foundation.shape.CircleShape)
            .tools123Clickable(interaction, onClick = onClick)
            .semantics { contentDescription = entryLabel },
        contentAlignment = Alignment.Center,
    ) {
        // The same flat mark the badge used to carry, so the entry stays recognizable.
        Icon(
            painter = painterResource(Tools123Icons.taskList),
            contentDescription = null,
            modifier = Modifier.size(m.icon),
            tint = ink,
        )
        if (tasks.isNotEmpty()) {
            Box(Modifier.align(Alignment.TopEnd).padding(3.dp)) {
                if (busy) {
                    Tools123Spinner(size = 12.dp, stroke = 2.dp, color = MaterialTheme.colorScheme.primary)
                } else {
                    Tools123CountBadge(count = 0, label = finished.toString())
                }
            }
        }
    }
}
