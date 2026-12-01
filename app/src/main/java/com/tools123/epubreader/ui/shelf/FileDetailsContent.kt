package com.tools123.epubreader.ui.shelf

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FileDetailsContent(
    name: String, path: String, modified: Long, bytes: Long?,
    directory: Boolean = false, onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.ui_details), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            DetailField(stringResource(R.string.tools_image_pdf_name), name)
            DetailField(stringResource(R.string.file_details_storage_path), path)
            DetailField(stringResource(R.string.shelf_sort_modified),
                if (modified > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(modified)) else "—")
            if (!directory) DetailField(stringResource(R.string.shelf_sort_size), bytes?.let(ShelfFiles::formatBytes) ?: "—")
        }
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.action_ok))
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
