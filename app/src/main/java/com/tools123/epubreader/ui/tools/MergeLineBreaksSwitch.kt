package com.tools123.epubreader.ui.tools

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R

@Composable
fun rememberMergeLineBreaks(): State<Boolean> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("text-translation", Context.MODE_PRIVATE) }
    val state = remember(prefs) { mutableStateOf(prefs.getBoolean("merge-line-breaks", false)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "merge-line-breaks") state.value = prefs.getBoolean(key, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

@Composable
fun MergeLineBreaksSwitch(onChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val enabled by rememberMergeLineBreaks()
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.tools_merge_breaks), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.tools_merge_breaks_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = {
            context.getSharedPreferences("text-translation", Context.MODE_PRIVATE).edit()
                .putBoolean("merge-line-breaks", it).apply()
            onChanged(it)
        })
    }
}
