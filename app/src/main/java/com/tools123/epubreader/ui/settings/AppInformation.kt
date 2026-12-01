package com.tools123.epubreader.ui.settings

import com.tools123.epubreader.ui.i18n.uiText

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.ui.design.*

private val informationEntries get() = listOf(
    com.tools123.epubreader.R.string.ui_about to R.drawable.ic_info_about,
    com.tools123.epubreader.R.string.ui_feedback to R.drawable.ic_info_feedback,
    com.tools123.epubreader.R.string.ui_request_a_feature to R.drawable.ic_info_feature,
    com.tools123.epubreader.R.string.ui_rate_app to R.drawable.ic_info_rate,
    com.tools123.epubreader.R.string.ui_faq to R.drawable.ic_info_faq,
    com.tools123.epubreader.R.string.ui_privacy_policy to R.drawable.ic_info_privacy,
    com.tools123.epubreader.R.string.ui_terms_of_use to R.drawable.ic_info_terms,
    com.tools123.epubreader.R.string.ui_share_app to R.drawable.ic_info_share,
)
private fun version(context: Context): String = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    "${info.versionName} (${info.longVersionCode})"
}.getOrDefault(uiText(com.tools123.epubreader.R.string.ui_unknown))
private fun storeUrl(context: Context) = "https://play.google.com/store/apps/details?id=${context.packageName}"
private fun launch(context: Context, intent: Intent) = runCatching { context.startActivity(intent) }.isSuccess
private fun share(context: Context, title: String, body: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, body)
    if (!launch(context, Intent.createChooser(intent, title))) Toast.makeText(context, uiText(com.tools123.epubreader.R.string.ui_no_app_available_for_sharing), Toast.LENGTH_SHORT).show()
}

@Composable
fun AppInformationSection(onOpen: (String) -> Unit) {
    val context = LocalContext.current
    Spacer(Modifier.height(16.dp))
    Tools123Divider()
    Text(uiText(com.tools123.epubreader.R.string.ui_help_and_app_information), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Tools123SettingsRow(title = uiText(R.string.pay_ai), icon = R.drawable.ic_info_about, summary = null, onClick = {
        com.tools123.epubreader.billing.DocumentAccess.get(context).showPaywall.value = true
    })
    informationEntries.forEach { (titleId, icon) ->
        val title = uiText(titleId)
        Tools123SettingsRow(title = title, icon = icon, summary = if (title == uiText(com.tools123.epubreader.R.string.ui_rate_app)) uiText(com.tools123.epubreader.R.string.ui_rate_on_google_play) else null, onClick = {
            when (titleId) {
                R.string.ui_share_app -> share(context, uiText(com.tools123.epubreader.R.string.ui_share_app), "${context.getString(R.string.app_name)}：阅读、翻译与文档问答。\n${storeUrl(context)}\n商店页面将在应用上架后可用。")
                R.string.ui_rate_app -> {
                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}")).setPackage("com.android.vending")
                    if (!launch(context, market) && !launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(storeUrl(context)))))
                        Toast.makeText(context, uiText(com.tools123.epubreader.R.string.ui_could_not_open_google_play_install_a_browser_and_try_again), Toast.LENGTH_SHORT).show()
                }
                else -> onOpen(context.resources.getResourceEntryName(titleId))
            }
        })
    }
    Text("${uiText(R.string.ui_version)} ${version(context)}", Modifier.fillMaxWidth().padding(20.dp), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun AppInformationPage(key: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val titleId = informationEntries.firstOrNull { context.resources.getResourceEntryName(it.first) == key }?.first
    val title = titleId?.let { uiText(it) } ?: key
    BackHandler(onBack = onBack)
    Tools123Page(topBar = { Tools123BackBar(title = title, onBack = onBack) }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (titleId == R.string.ui_feedback || titleId == R.string.ui_request_a_feature) {
                FeedbackForm(key, title, feature = titleId == R.string.ui_request_a_feature)
            } else {
                val legal = titleId == R.string.ui_privacy_policy || titleId == R.string.ui_terms_of_use
                val locale = com.tools123.epubreader.core.AppUiLocale.current.language
                var english by androidx.compose.runtime.saveable.rememberSaveable(key, locale) { mutableStateOf(locale != "zh") }
                if (legal) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilterChip(!english, { english = false }, { Text("中文") })
                        androidx.compose.material3.FilterChip(english, { english = true }, { Text("English") })
                    }
                }
                val sections = when (titleId) {
                    R.string.ui_about -> listOf("${context.getString(R.string.app_name)}" to uiText(com.tools123.epubreader.R.string.about_app_features), uiText(com.tools123.epubreader.R.string.ui_version) to version(context), uiText(com.tools123.epubreader.R.string.ui_contact_and_feedback) to uiText(com.tools123.epubreader.R.string.ui_use_feedback_or_request_a_feature_in_settings_to_write_and_share))
                    R.string.ui_faq -> listOf(
                        uiText(R.string.faq_roadmap_title) to uiText(R.string.faq_roadmap_body),
                        uiText(R.string.pay_free) to (uiText(R.string.pay_note) + "\n" + uiText(R.string.ai_subscription_required)),
                        uiText(com.tools123.epubreader.R.string.i18n_why_is_ai_paused_ab560) to uiText(com.tools123.epubreader.R.string.i18n_check_the_battery_protection_threshold_ai_equalization__e20cc),
                        uiText(com.tools123.epubreader.R.string.i18n_where_are_deleted_files_49dc1) to uiText(com.tools123.epubreader.R.string.i18n_files_are_moved_to_trash_restore_or_permanently_delete__a259c),
                        uiText(com.tools123.epubreader.R.string.i18n_where_are_browser_downloads_05a28) to uiText(com.tools123.epubreader.R.string.i18n_browser_downloads_use_the_system_download_service_and_a_08042))
                    R.string.ui_privacy_policy -> legalPrivacy(english)
                    R.string.ui_terms_of_use -> legalTerms(english)
                    else -> emptyList()
                }
                sections.forEach { (heading, body) ->
                    Text(heading, style = MaterialTheme.typography.titleMedium)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                    Tools123Divider()
                }
                if (legal) {
                    androidx.compose.material3.TextButton(onClick = {
                        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(LEGAL_URL)))
                    }) { Text(if (english) "View public policy page" else "查看公开政策页面") }
                }
            }
        }
    }
}
