package com.tools123.epubreader.ui.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Uses the same destinations and callbacks as the compact bottom navigation. */
@Composable
fun Tools123NavigationRail(items: List<Tools123TabItem>, selectedIndex: Int, bottomAligned: Boolean = false, onSelect: (Int) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.fillMaxHeight().width(88.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
            verticalArrangement = if (bottomAligned) Arrangement.Bottom else Arrangement.Top,
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            items.forEachIndexed { index, item ->
                NavigationRailItem(
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) },
                    icon = { Icon(painterResource(if (index == selectedIndex) item.selectedIcon else item.icon), null) },
                    label = { Text(item.label, maxLines = 1) },
                )
            }
        }
    }
}
