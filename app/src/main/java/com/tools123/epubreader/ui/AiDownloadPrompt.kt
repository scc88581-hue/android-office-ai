package com.tools123.epubreader.ui
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import com.tools123.epubreader.R
import com.tools123.epubreader.data.offline.AiDownloads
@Composable
fun AiDownloadPrompt() {
    val request by AiDownloads.pending.collectAsState()
    val notice by AiDownloads.notice.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(notice) {
        notice?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        AiDownloads.notice.value = null
    }
    request?.let { r -> AlertDialog(onDismissRequest = { AiDownloads.pending.value = null },
        title = { Text(stringResource(R.string.ux_download_title)) },
        text = { Text(stringResource(R.string.ux_download_detail, r.key, r.size)) },
        confirmButton = { TextButton(onClick = AiDownloads::confirm) { Text(stringResource(R.string.ux_download_now)) } },
        dismissButton = { TextButton(onClick = { AiDownloads.pending.value = null }) { Text(stringResource(R.string.ux_download_later)) } }) }
}
