package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.ui.i18n.uiText

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast
import java.util.UUID

/** System-owned transfers survive leaving the browser and save into public Downloads. */
object BrowserDownloads {
    fun enqueue(context: Context, url: String, userAgent: String?, disposition: String?, mime: String?, taskFile: Boolean = false): Long? {
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
            notice(context, uiText(com.tools123.epubreader.R.string.label_use_a_direct_download_link_from_the_website))
            return null
        }
        return runCatching {
            // Generic binary responses must not rename a server-provided .pdf/.xlsx/etc. to .bin.
            val namingMime = mime?.takeUnless { it.substringBefore(';').trim().equals("application/octet-stream", true) }
            val name = safeName(URLUtil.guessFileName(url, disposition, if (disposition.isNullOrBlank()) namingMime else null))
            if (taskFile) require(name.substringAfterLast('.', "").lowercase() in setOf(
                "epub","pdf","mobi","azw3","fb2","txt","zip","cbz","doc","docx","xlsx","pptx",
                "odt","csv","md","rtf","jpg","jpeg","png","webp","gif","mp3","m4a","mp4","ogg"
            )) { uiText(com.tools123.epubreader.R.string.label_the_isolated_task_tab_accepts_documents_ebooks_archives) }
            // Unique destinations also protect files belonging to other applications and pending jobs.
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val destination = name.substring(0, dot) + "-" + UUID.randomUUID().toString().take(8) + name.substring(dot)
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setDescription(context.getString(com.tools123.epubreader.R.string.download_destination, destination))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, destination)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
            mime?.takeIf { it.isNotBlank() }?.let(request::setMimeType)
            userAgent?.takeIf { it.isNotBlank() }?.let { request.addRequestHeader("User-Agent", it) }
            if (!taskFile) CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let {
                request.addRequestHeader("Cookie", it)
            }
            context.getSystemService(DownloadManager::class.java).enqueue(request)
        }.onSuccess {
            notice(context, uiText(com.tools123.epubreader.R.string.label_download_started_check_progress_in_downloads))
        }.onFailure {
            notice(context, it.message ?: uiText(com.tools123.epubreader.R.string.label_could_not_start_the_download_check_that_the_system_down))
        }.getOrNull()
    }

    internal fun safeName(raw: String): String = raw
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        .trim().trim('.').take(70).ifBlank { "download" }

    private fun notice(context: Context, message: String) =
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}
