package com.tools123.epubreader.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.stats.StatsCalculator
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Plate
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123StatPlate
import com.tools123.epubreader.ui.design.designMetrics

@Composable
fun StatsScreen(container: AppContainer, onBack: () -> Unit) {
    val factory = remember(container.stats, container.uiText) {
        StatsViewModel.factory(container.stats, container.uiText)
    }
    val vm: StatsViewModel = viewModel(factory = factory)
    val state by vm.state.collectAsState()

    Tools123Page(topBar = { Tools123BackBar(stringResource(R.string.stats_title), onBack) }) { _ ->
        Box(Modifier.fillMaxSize()) {
            when {
                state.loading -> Tools123Spinner(
                    modifier = Modifier.align(Alignment.Center),
                    size = 26.dp,
                    stroke = 2.4.dp,
                )
                state.error != null -> Tools123EmptyState(
                    icon = Tools123Icons.alert,
                    title = state.error.orEmpty(),
                    modifier = Modifier.align(Alignment.Center),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = vm::refresh,
                )
                else -> StatsContent(state = state)
            }
        }
    }
}

@Composable
private fun StatsContent(state: StatsUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = designMetrics().gutter, vertical = designMetrics().gap)
            .padding(bottom = designMetrics().gapWide),
        verticalArrangement = Arrangement.spacedBy(designMetrics().gap),
    ) {
        SummaryRow(state)
        Tools123Plate(
            modifier = Modifier.fillMaxWidth(),
            fill = MaterialTheme.colorScheme.surfaceContainer,
            contentPadding = 14.dp,
        ) {
            Column {
                Text(
                    stringResource(R.string.stats_last_7_days),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatsChart(
                    daily = state.daily,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )
                if (state.daily.isNotEmpty() && state.daily.all { it.seconds <= 0L }) {
                    Text(
                        text = stringResource(R.string.stats_no_recent_reading),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryRow(state: StatsUiState) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(designMetrics().gapTight),
    ) {
        Tools123StatPlate(
            value = durationText(state.totalSeconds),
            label = stringResource(R.string.stats_total_time),
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        Tools123StatPlate(
            value = "${state.readBooks}",
            label = stringResource(R.string.stats_books_read),
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        Tools123StatPlate(
            value = "${state.finishedBooks}",
            label = stringResource(R.string.stats_books_finished),
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun durationText(seconds: Long): String {
    val (hours, minutes) = StatsCalculator.durationParts(seconds)
    return when {
        hours <= 0L -> stringResource(R.string.stats_duration_minutes, minutes)
        minutes == 0L -> stringResource(R.string.stats_duration_hours, hours)
        else -> stringResource(R.string.stats_duration_hours_minutes, hours, minutes)
    }
}

@Composable
private fun StatsChart(daily: List<StatsCalculator.DailyReading>, modifier: Modifier = Modifier) {    if (daily.isEmpty()) return
    val barColor = MaterialTheme.colorScheme.primary
    val dateStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val valueStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val textMeasurer = rememberTextMeasurer()
    val valueLineHeight = textMeasurer.measure(AnnotatedString("0"), valueStyle).size.height
    val dateLineHeight = textMeasurer.measure(AnnotatedString("00-00"), dateStyle).size.height

    Canvas(modifier.height(180.dp)) {
        val slot = size.width / daily.size
        val barWidth = slot * 0.55f
        val gap = 2.dp.toPx()
        val dateRowHeight = dateLineHeight.toFloat()
        val labelSpace = valueLineHeight.toFloat() + gap
        val baseY = size.height - dateRowHeight
        val maxValueHeight = baseY - labelSpace
        val heights = BarChartGeometry.barHeights(
            values = daily.map { it.seconds },
            maxHeight = maxValueHeight,
            minVisible = 2.dp.toPx(),
        )
        val corner = CornerRadius(barWidth / 3f, barWidth / 3f)

        daily.forEachIndexed { index, day ->
            val barHeight = heights[index]
            val left = index * slot + (slot - barWidth) / 2f
            val top = baseY - barHeight
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = corner,
            )

            if (day.seconds > 0L) {
                val minutes = day.seconds / 60
                val label = if (minutes <= 0L) "<1" else minutes.toString()
                val measured = textMeasurer.measure(AnnotatedString(label), valueStyle)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(
                        x = (index * slot + (slot - measured.size.width) / 2f)
                            .coerceIn(0f, (size.width - measured.size.width).coerceAtLeast(0f)),
                        y = (top - gap - measured.size.height).coerceAtLeast(0f),
                    ),
                )
            }

            val dateLayout = textMeasurer.measure(AnnotatedString(day.day.takeLast(5)), dateStyle)
            drawText(
                textLayoutResult = dateLayout,
                topLeft = Offset(
                    x = (index * slot + (slot - dateLayout.size.width) / 2f)
                        .coerceIn(0f, (size.width - dateLayout.size.width).coerceAtLeast(0f)),
                    y = baseY,
                ),
            )
        }
    }
}
