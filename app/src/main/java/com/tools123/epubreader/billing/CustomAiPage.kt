package com.tools123.epubreader.billing

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tools123.epubreader.R
import com.tools123.epubreader.net.AiCapability
import com.tools123.epubreader.net.OnlineAiSettings

@Composable
internal fun CustomAiPage(activity: ComponentActivity, onBack: () -> Unit, onSaved: () -> Unit) {
    val settings = remember(activity) { OnlineAiSettings(activity.applicationContext) }
    val initial = remember(settings) { runCatching { settings.customProfile() } }
    val profile = initial.getOrNull()
    var enabled by remember { mutableStateOf(profile?.enabled ?: true) }
    var endpoint by remember { mutableStateOf(profile?.endpoint.orEmpty()) }
    var secret by remember { mutableStateOf(profile?.apiKey.orEmpty()) }
    var model by remember { mutableStateOf(profile?.model.orEmpty()) }
    var image by remember { mutableStateOf(profile?.capabilityModels?.get(AiCapability.IMAGE_EDIT).orEmpty()) }
    var error by remember { mutableIntStateOf(if (initial.isFailure) R.string.ui_could_not_load_service_settings else 0) }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.custom_ai_title), style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.pay_custom_api_preview))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ui_enable_service), Modifier.weight(1f))
                        Switch(enabled, { enabled = it })
                    }
                    OutlinedTextField(endpoint, {
                        if (endpoint.trim() != it.trim()) secret = ""
                        endpoint = it
                    }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                        label = { Text(stringResource(R.string.ui_api_url)) },
                        placeholder = { Text("https://api.example.com/v1") })
                    OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                        label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                        label = { Text(stringResource(R.string.ui_model_endpoint_id)) })
                    OutlinedTextField(image, { image = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                        label = { Text(stringResource(R.string.custom_image_model)) })
                    if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_cancel)) }
                    Button(onClick = {
                        try {
                            settings.configureCustom(endpoint, model, secret, image, enabled)
                            onSaved()
                        } catch (_: IllegalArgumentException) {
                            error = R.string.custom_api_invalid
                        } catch (_: Exception) {
                            error = R.string.ui_could_not_save
                        }
                    }, enabled = initial.isSuccess && (!enabled || (endpoint.isNotBlank() && model.isNotBlank())),
                        modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_save)) }
                }
            }
        }
    }
}
