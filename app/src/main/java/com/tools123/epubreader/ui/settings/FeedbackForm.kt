package com.tools123.epubreader.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.tools123.epubreader.R
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.i18n.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val maxCharacters = 5000
private val feedbackClient = OkHttpClient.Builder().followRedirects(false)
    .callTimeout(25, TimeUnit.SECONDS).build()

private fun sendFeedback(context: Context, feature: Boolean, id: String, message: String): Int {
    val config = context.assets.open("model-access.json").bufferedReader().use { JSONObject(it.readText()) }
    val url = config.getString("baseUrl").toHttpUrl().newBuilder()
        .addPathSegment(config.getString(if (feature) "featurePath" else "feedbackPath")).build()
    require(url.isHttps)
    val body = JSONObject().put("message", message).put("id", id).toString()
    val request = Request.Builder().url(url).header("Authorization", "Bearer " + config.getString("submissionToken"))
        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
    return feedbackClient.newCall(request).execute().use { it.code }
}

@Composable
internal fun FeedbackForm(key: String, title: String, feature: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("feedback_drafts", Context.MODE_PRIVATE) }
    var draft by remember(key) { mutableStateOf(prefs.getString(key, prefs.getString(title, "")).orEmpty()) }
    var sending by remember(key) { mutableStateOf(false) }
    var status by remember(key) { mutableIntStateOf(0) }
    Text(uiText(if (feature) R.string.ui_describe_the_feature_when_you_would_use_it_and_the_expected_resul
                else R.string.ui_describe_the_steps_actual_result_and_expected_result_do_not_inclu))
    Tools123Field(value = draft, onValueChange = { value ->
        val count = value.codePointCount(0, value.length)
        val limited = if (count > maxCharacters) value.substring(0, value.offsetByCodePoints(0, maxCharacters)) else value
        if (limited != draft) {
            draft = limited
            status = 0
            prefs.edit().putString(key, draft).remove("$key.id").apply()
        }
    }, label = uiText(R.string.ui_message_up_to_5_000_characters), enabled = !sending,
        supporting = "${draft.codePointCount(0, draft.length)} / $maxCharacters",
        modifier = Modifier.fillMaxWidth(), singleLine = false, minLines = 4)
    Text(uiText(R.string.feedback_notice), style = MaterialTheme.typography.bodySmall)
    Tools123Button(label = uiText(if (sending) R.string.feedback_sending else R.string.ui_send_message),
        enabled = !sending && draft.isNotBlank(), onClick = {
            if (sending) return@Tools123Button
            sending = true
            status = 0
            val message = draft
            val id = prefs.getString("$key.id", null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("$key.id", it).apply()
            }
            scope.launch {
                try {
                    val code = withContext(Dispatchers.IO) { sendFeedback(context, feature, id, message) }
                    status = when (code) {
                        200, 201 -> {
                            prefs.edit().remove(key).remove(title).remove("$key.id").apply()
                            draft = ""
                            R.string.feedback_sent
                        }
                        429 -> R.string.error_rate_limited
                        400, 413 -> R.string.feedback_invalid
                        else -> R.string.feedback_failed
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status = R.string.feedback_failed
                } finally {
                    sending = false
                }
            }
        })
    if (status != 0) Text(uiText(status), style = MaterialTheme.typography.bodyMedium)
}
