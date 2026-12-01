package com.tools123.epubreader.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.prefs.AppAppearance
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.theme.AppPalette

@Composable
internal fun AppearanceChoices() {
    val settings = Tools123ReaderApp.instance.container.appearance
    val selected by settings.mode.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.app_appearance), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppAppearance.entries.forEach { mode ->
                val active = selected == mode
                val label = when (mode) {
                    AppAppearance.SYSTEM -> R.string.appearance_follow_system
                    AppAppearance.LIGHT -> R.string.appearance_light
                    AppAppearance.DARK -> R.string.reader_theme_dark
                }
                Column(Modifier.weight(1f).clip(shape)
                    .selectable(active, role = Role.RadioButton, onClick = { settings.select(mode) })
                    .border(if (active) 2.dp else 1.dp, if (active) scheme.primary else scheme.outlineVariant, shape)
                    .padding(7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box {
                        AppearancePreview(mode)
                        if (active) Icon(painterResource(Tools123Icons.check), null,
                            Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp),
                            tint = AppPalette.hexToColor(if (mode == AppAppearance.LIGHT) AppPalette.LIGHT_PRIMARY else AppPalette.DARK_PRIMARY))
                    }
                    Text(stringResource(label), Modifier.padding(top = 6.dp), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun AppearancePreview(mode: AppAppearance) {
    Canvas(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(6.dp))) {
        val width = size.width
        val height = size.height
        fun drawPage(dark: Boolean, left: Float, right: Float) = clipRect(left = left, right = right) {
            val paper = AppPalette.hexToColor(if (dark) AppPalette.DARK_SURFACE else AppPalette.LIGHT_SURFACE)
            val ink = AppPalette.hexToColor(if (dark) AppPalette.DARK_ON_SURFACE else AppPalette.LIGHT_ON_SURFACE)
            val accent = AppPalette.hexToColor(if (dark) AppPalette.DARK_PRIMARY else AppPalette.LIGHT_PRIMARY)
            drawRect(paper)
            val corner = CornerRadius(2.dp.toPx())
            drawRoundRect(accent, Offset(width * .12f, height * .2f), Size(width * .25f, height * .12f), corner)
            drawRoundRect(ink.copy(alpha = .7f), Offset(width * .12f, height * .48f), Size(width * .76f, height * .08f), corner)
            drawRoundRect(ink.copy(alpha = .45f), Offset(width * .12f, height * .68f), Size(width * .54f, height * .08f), corner)
        }
        when (mode) {
            AppAppearance.LIGHT -> drawPage(false, 0f, width)
            AppAppearance.DARK -> drawPage(true, 0f, width)
            AppAppearance.SYSTEM -> {
                drawPage(false, 0f, width / 2)
                drawPage(true, width / 2, width)
            }
        }
    }
}
