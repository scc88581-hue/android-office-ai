package com.tools123.epubreader.billing

import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import com.tools123.epubreader.BuildConfig
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.ChatFileOperation

@Composable
internal fun ProDialogHost(activity: ComponentActivity) {
    val access = remember(activity) { DocumentAccess.get(activity) }
    val play = remember(activity) { PlayCheckout(access) }
    val lifetimeEntry by access.showPaywall.collectAsState()
    val weeklyEntry by access.showWeekly.collectAsState()
    val weeklyPrice by play.weeklyPrice.collectAsState()
    val annualPrice by play.annualPrice.collectAsState()
    val lifetimeOwned by access.paid.collectAsState()
    val testVipUntil by access.testVipUntil.collectAsState()
    val scope = rememberCoroutineScope()
    val weeklyUntil by access.weeklyUntil.collectAsState()
    val weeklyOwned by produceState(access.hasCurrentWeek(), weeklyUntil) {
        value = access.hasCurrentWeek()
        if (value) {
            kotlinx.coroutines.delay((weeklyUntil - System.currentTimeMillis()).coerceAtLeast(0L))
            value = false
        }
    }
    val message by play.message.collectAsState()
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) {
            play.refresh()
            scope.launch { access.refreshTestVip() }
        } }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer); play.close() }
    }
    if (!weeklyEntry && !lifetimeEntry) return
    var weekly by rememberSaveable(weeklyEntry) { mutableStateOf(true) }
    LaunchedEffect(Unit) { play.refresh() }
    val close = { access.showWeekly.value = false; access.showPaywall.value = false }
    val owned = System.currentTimeMillis() < testVipUntil || lifetimeOwned || weeklyOwned
    val subscription by play.subscription.collectAsState()
    val returnAfterVerification = rememberSaveable { !owned }
    LaunchedEffect(subscription) {
        if (returnAfterVerification && subscription == PlayCheckout.SubscriptionState.Active) {
            android.widget.Toast.makeText(activity, R.string.pay_active, android.widget.Toast.LENGTH_SHORT).show()
            close()
        }
    }
    var configure by rememberSaveable { mutableStateOf(false) }
    if (configure) {
        CustomAiPage(activity, onBack = { configure = false }, onSaved = close)
        return
    }
    val selectedPrice = if (weekly) weeklyPrice else annualPrice
    val weeklyLabel = weeklyPrice ?: "—"
    val annualLabel = annualPrice ?: "—"
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val paper = MaterialTheme.colorScheme.surface
    val blue = if (dark) Color(0xFF9EAEFF) else Color(0xFF2948D5)
    val tint = if (dark) Color(0xFF293249) else Color(0xFFE9EDFF)
    val ink = MaterialTheme.colorScheme.onSurface
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = paper, contentColor = ink) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) {
                        Icon(painterResource(R.drawable.ic_as_close), stringResource(R.string.action_close), Modifier.size(22.dp))
                    }
                    Text("NibFox AI", Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    TextButton(onClick = play::refresh) { Text(stringResource(R.string.pro_restore), color = ink) }
                }
                OutlinedButton(onClick = { configure = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text(stringResource(R.string.custom_ai_title))
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.14f)) {
                            Text(stringResource(R.string.pay_headline), fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 33.sp)
                            Text(stringResource(R.string.pay_subtitle), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        Image(painterResource(R.drawable.ic_paywall_document_edit), null, Modifier.weight(1f).aspectRatio(1.15f))
                    }
                    Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlanCard(R.string.pay_weekly, weeklyLabel, weekly, blue, tint, Modifier.weight(1f)) { weekly = true }
                        PlanCard(R.string.pay_annual, annualLabel, !weekly, blue, tint, Modifier.weight(1f)) { weekly = false }
                    }
                    Text(stringResource(R.string.pay_compare), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    val free = stringResource(R.string.pay_free)
                    val unlocked = stringResource(R.string.pay_unlocked)
                    val rows = buildList {
                        add(listOf(stringResource(R.string.pay_benefit), free, stringResource(R.string.pay_weekly), stringResource(R.string.pay_annual)))
                        add(listOf(stringResource(R.string.pay_reading), "✓", "✓", "✓"))
                        run {
                            add(listOf(stringResource(R.string.pay_ai), "—", unlocked, unlocked))
                        }
                        add(listOf(stringResource(R.string.pay_docs), "✓", "✓", "✓"))
                    }
                    val shape = RoundedCornerShape(12.dp)
                    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)) {
                        rows.forEachIndexed { row, cells ->
                            if (row > 0) HorizontalDivider()
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                cells.forEachIndexed { col, value ->
                                    run {
                                        val active = col == if (weekly) 2 else 3
                                        Box(Modifier.weight(if (col == 0) 1.2f else 1f).fillMaxHeight()
                                            .background(if (active) tint else Color.Transparent).padding(horizontal = 5.dp, vertical = 9.dp),
                                            contentAlignment = if (col == 0) Alignment.CenterStart else Alignment.Center) {
                                            Text(value, color = if (active) blue else ink, fontWeight = if (row == 0 || active) FontWeight.SemiBold else FontWeight.Normal,
                                                textAlign = if (col == 0) TextAlign.Start else TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.pay_custom_api_preview),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.pay_support),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(stringResource(R.string.ui_faq), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        PaywallAnswer(R.string.faq_roadmap_title, R.string.faq_roadmap_body, initiallyExpanded = true)
                        HorizontalDivider()
                        PaywallAnswer(R.string.pay_examples_title, R.string.pay_examples_answer)
                        HorizontalDivider()
                        PaywallAnswer(R.string.pay_data_title, R.string.pay_data_answer)
                        HorizontalDivider()
                        PaywallAnswer(R.string.pay_cancel_title, R.string.pay_cancel_answer)
                    }
                    var showTools by rememberSaveable { mutableStateOf(false) }
                    Surface(
                        onClick = { showTools = !showTools },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.pay_note), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Icon(painterResource(if (showTools) com.tools123.epubreader.ui.design.Tools123Icons.chevronUp else com.tools123.epubreader.ui.design.Tools123Icons.chevronDown), null, Modifier.size(18.dp))
                        }
                    }
                    if (showTools) ProcessingList()
                }
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val status = when {
                        owned -> null
                        subscription == PlayCheckout.SubscriptionState.Verifying -> R.string.subscription_verifying
                        subscription == PlayCheckout.SubscriptionState.Retry -> R.string.subscription_retry_status
                        subscription == PlayCheckout.SubscriptionState.Pending -> R.string.pro_pending
                        message == R.string.pro_pending || message == R.string.pro_network -> message
                        selectedPrice == null -> R.string.pro_unavailable
                        else -> null
                    }
                    status?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall) }
                    val shape = RoundedCornerShape(13.dp)
                    val primaryColors = ButtonDefaults.buttonColors(containerColor = blue, contentColor = if (dark) Color.Black else Color.White)
                    if (owned) {
                        Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = shape, colors = primaryColors) {
                            Text(stringResource(if (lifetimeOwned) R.string.pro_owned else R.string.pay_active))
                        }
                    } else if (subscription in setOf(PlayCheckout.SubscriptionState.Verifying, PlayCheckout.SubscriptionState.Retry, PlayCheckout.SubscriptionState.Pending)) {
                        if (subscription == PlayCheckout.SubscriptionState.Retry) {
                            Button(onClick = play::retryVerification, modifier = Modifier.fillMaxWidth(),
                                shape = shape, colors = primaryColors) { Text(stringResource(R.string.subscription_retry)) }
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val buttonSize = Modifier.fillMaxHeight().heightIn(min = 48.dp)
                            val padding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            OutlinedButton(onClick = close, modifier = Modifier.weight(1f).then(buttonSize),
                                shape = shape, contentPadding = padding) {
                                Text(stringResource(R.string.pay_continue_free), textAlign = TextAlign.Center, color = ink)
                            }
                            Button(onClick = { play.buy(activity, weekly) }, enabled = selectedPrice != null && subscription == PlayCheckout.SubscriptionState.Available,
                                modifier = Modifier.weight(1.35f).then(buttonSize), shape = shape, contentPadding = padding, colors = primaryColors) {
                                val label = if (selectedPrice == null) stringResource(if (weekly) R.string.pay_weekly else R.string.pay_annual)
                                    else stringResource(if (weekly) R.string.pay_buyweek else R.string.pay_buyannual, selectedPrice)
                                Text(label, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    if (!owned && selectedPrice != null && subscription == PlayCheckout.SubscriptionState.Available) Text(stringResource(if (weekly) R.string.pay_renew else R.string.pay_annual_renew), Modifier.padding(top = 4.dp),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun PaywallAnswer(title: Int, answer: Int, initiallyExpanded: Boolean = false) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Icon(painterResource(if (expanded) com.tools123.epubreader.ui.design.Tools123Icons.chevronUp
                else com.tools123.epubreader.ui.design.Tools123Icons.chevronDown), null, Modifier.size(18.dp))
        }
        if (expanded) Text(stringResource(answer), Modifier.padding(bottom = 6.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlanCard(terms: Int, price: String, selected: Boolean, blue: Color, tint: Color, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxHeight().clip(shape).background(if (selected) tint else Color.Transparent)
        .border(if (selected) 2.dp else 1.dp, if (selected) blue else MaterialTheme.colorScheme.outlineVariant, shape)
        .selectable(selected, role = Role.RadioButton, onClick = choose).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RadioButton(selected, onClick = null, modifier = Modifier.size(19.dp), colors = RadioButtonDefaults.colors(selectedColor = blue))
            Text(stringResource(terms), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        }
        Text(price, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ProcessingList() {
    val labels = remember {
        (listOf(R.string.tools_pdf_chinese_ocr, R.string.tools_crop_margins, R.string.tools_document_ocr, R.string.tools_merge,
            R.string.tools_extract, R.string.tools_rotate, R.string.tools_pdf_watermark, R.string.tools_pdf_sign) +
            ChatFileOperation.entries.map { it.label }).distinct()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { label ->
                    Surface(Modifier.weight(1f), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(stringResource(label), Modifier.padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
