package com.tools123.epubreader.ui.tools

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.ui.design.Tools123ToolTile
import com.tools123.epubreader.ui.design.designMetrics


data class ToolTile(
    val label: Int,
    /** A 32-unit vector from design/tools/generate.mjs with consistent stroke and optical bounds. */
    @DrawableRes val icon: Int,
    val onClick: () -> Unit,
)

/**
 * The tool grid: columns follow the available width and font scale, each one the mark and its name.
 *
 * The marks keep their own colours because every one of them was picked against a light ground, so the
 * plate stays paper in both themes. Pressing a plate squeezes it and washes it, which is how every other
 * control in the app answers a tap.
 */
@Composable
fun ToolGrid(tiles: List<ToolTile>, enabled: Boolean, onLongClick: (() -> Unit)? = null, keepPairs: Boolean = false) {
    val m = designMetrics()
    val plate = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer
    val dark = com.tools123.epubreader.ui.theme.inkScheme()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val capacity = (maxWidth.value / (84f * fontScale)).toInt().coerceIn(2, 8)
        val columns = if (keepPairs && capacity == 3) 2 else capacity
        Column {
            tiles.chunked(columns).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = m.gapTight),
                    horizontalArrangement = Arrangement.spacedBy(m.gapTight),
                ) {
                    row.forEach { tile ->
                        val label = stringResource(tile.label)
                        Tools123ToolTile(
                            label = label,
                            icon = if (dark) darkToolIcon(tile.icon) else tile.icon,
                            onClick = tile.onClick,
                            onLongClick = onLongClick,
                            modifier = Modifier.weight(1f),
                            enabled = enabled,
                            iconSize = 34.dp,
                            plateSize = 54.dp,
                            containerColor = androidx.compose.ui.graphics.Color.Transparent,
                            plate = plate,
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}



private fun darkToolIcon(icon: Int): Int = when (icon) {
    com.tools123.epubreader.R.drawable.ic_tool_album_pdf -> com.tools123.epubreader.R.drawable.ic_tool_album_pdf_dark
    com.tools123.epubreader.R.drawable.ic_tool_album_translate -> com.tools123.epubreader.R.drawable.ic_tool_album_translate_dark
    com.tools123.epubreader.R.drawable.ic_tool_code_album -> com.tools123.epubreader.R.drawable.ic_tool_code_album_dark
    com.tools123.epubreader.R.drawable.ic_tool_code_photo -> com.tools123.epubreader.R.drawable.ic_tool_code_photo_dark
    com.tools123.epubreader.R.drawable.ic_tool_merge -> com.tools123.epubreader.R.drawable.ic_tool_merge_dark
    com.tools123.epubreader.R.drawable.ic_tool_office_pdf -> com.tools123.epubreader.R.drawable.ic_tool_office_pdf_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_decrypt -> com.tools123.epubreader.R.drawable.ic_tool_pdf_decrypt_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_encrypt -> com.tools123.epubreader.R.drawable.ic_tool_pdf_encrypt_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_images -> com.tools123.epubreader.R.drawable.ic_tool_pdf_images_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_long -> com.tools123.epubreader.R.drawable.ic_tool_pdf_long_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_sign -> com.tools123.epubreader.R.drawable.ic_tool_pdf_sign_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_watermark -> com.tools123.epubreader.R.drawable.ic_tool_pdf_watermark_dark
    com.tools123.epubreader.R.drawable.ic_tool_pdf_word -> com.tools123.epubreader.R.drawable.ic_tool_pdf_word_dark
    com.tools123.epubreader.R.drawable.ic_tool_photo_translate -> com.tools123.epubreader.R.drawable.ic_tool_photo_translate_dark
    com.tools123.epubreader.R.drawable.ic_tool_text_translate -> com.tools123.epubreader.R.drawable.ic_tool_text_translate_dark
    else -> icon
}
