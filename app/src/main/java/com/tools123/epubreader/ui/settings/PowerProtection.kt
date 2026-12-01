package com.tools123.epubreader.ui.settings

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.data.offline.AiPolicy

@Composable
fun PowerProtection() {
    val power by AiPolicy.state.collectAsState()
    var draft by remember(power.threshold) { mutableFloatStateOf(power.threshold.toFloat()) }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(uiText(com.tools123.epubreader.R.string.ui_battery_protection), style = MaterialTheme.typography.titleMedium)
        Text(uiText(com.tools123.epubreader.R.string.battery_ai_threshold, draft.toInt(), power.battery), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(8.dp).background(Brush.horizontalGradient(
                0f to Color(0xFFE35C55), .1f to Color(0xFFE35C55), .3f to Color(0xFFF0B34A), .5f to Color(0xFF55AD7A), 1f to Color(0xFF55AD7A))))
            Slider(value = draft, onValueChange = { draft = it.coerceAtLeast(10f) }, onValueChangeFinished = { AiPolicy.threshold(draft.toInt()) },
                valueRange = 0f..100f, steps = 99,
                colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent))
        }
        Text(uiText(com.tools123.epubreader.R.string.battery_ai_note), style = MaterialTheme.typography.bodySmall)
    }
}
