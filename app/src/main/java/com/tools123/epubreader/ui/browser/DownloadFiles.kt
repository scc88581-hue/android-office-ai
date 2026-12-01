package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.ui.i18n.uiText

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class DownloadItem(val id: Long, val name: String, val path: String?, val status: Int,
    val bytes: Long, val total: Long, val uri: Uri?, val model: String?) {
    val active get() = status in setOf(DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED, DownloadManager.STATUS_RUNNING)
}

internal class DownloadFiles(private val context: Context) {
    private val dm = context.getSystemService(DownloadManager::class.java)
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("browser_download_files", Context.MODE_PRIVATE)
    private val media = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun list(): List<DownloadItem> = buildList {
        dm.query(DownloadManager.Query())?.use { c ->
            fun str(key: String) = c.getString(c.getColumnIndexOrThrow(key))
            fun num(key: String) = c.getLong(c.getColumnIndexOrThrow(key))
            while (c.moveToNext()) {
                val id = num(DownloadManager.COLUMN_ID)
                val status = num(DownloadManager.COLUMN_STATUS).toInt()
                val path = str(DownloadManager.COLUMN_LOCAL_URI)?.let { Uri.parse(it).path }
                val renamed = prefs.getString("media-$id", null)?.let(Uri::parse)
                val uri = renamed ?: dm.getUriForDownloadedFile(id)
                val name = prefs.getString("name-$id", null) ?: str(DownloadManager.COLUMN_TITLE).orEmpty()
                val kind = if (uri != null && name.endsWith(".gguf", true)) runCatching {
                    resolver.openInputStream(uri)?.use { modelKind(it.readNBytes(4096)) }
                }.getOrNull() else null
                add(DownloadItem(id, name, path, status, num(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    num(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), uri, kind))
            }
        }
    }

    private fun mediaUri(item: DownloadItem): Uri {
        prefs.getString("media-${item.id}", null)?.let { return Uri.parse(it) }
        val path = requireNotNull(item.path)
        resolver.query(media, arrayOf("_id"), "_data=?", arrayOf(path), null)?.use {
            if (it.moveToFirst()) return ContentUris.withAppendedId(media, it.getLong(0))
        }
        error(uiText(com.tools123.epubreader.R.string.label_downloaded_file_not_found))
    }

    fun rename(item: DownloadItem, name: String) {
        require(name.isNotBlank() && name == BrowserDownloads.safeName(name)) { uiText(com.tools123.epubreader.R.string.label_invalid_filename) }
        val uri = mediaUri(item)
        val values = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name) }
        check(resolver.update(uri, values, null, null) == 1) { uiText(com.tools123.epubreader.R.string.label_could_not_rename_file) }
        val actual = resolver.query(uri, arrayOf("_display_name"), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: name
        prefs.edit().putString("media-${item.id}", uri.toString()).putString("name-${item.id}", actual).commit()
    }

    fun delete(item: DownloadItem) {
        prefs.getString("media-${item.id}", null)?.let { resolver.delete(Uri.parse(it), null, null) }
        dm.remove(item.id)
        prefs.edit().remove("media-${item.id}").remove("name-${item.id}").remove("book-${item.id}").apply()
    }
    fun book(id: Long) = prefs.getString("book-$id", null)
    fun rememberBook(id: Long, bookId: String) { prefs.edit().putString("book-$id", bookId).apply() }

    companion object {
        // Recognize GGUF metadata fields, including their encoded lengths and value type.
        fun modelKind(header: ByteArray): String? {
            if (header.size < 24) return null
            val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (b.int != 0x46554747 || b.int !in 2..3 || b.long <= 0 || b.long <= 0) return null
            val data = header.toString(Charsets.ISO_8859_1)
            fun field(key: String, value: String): Boolean {
                val encoded = ByteBuffer.allocate(20 + key.length + value.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(key.length.toLong()).put(key.toByteArray()).putInt(8)
                    .putLong(value.length.toLong()).put(value.toByteArray()).array()
                return data.contains(encoded.toString(Charsets.ISO_8859_1))
            }
            return when {
                field("general.architecture", "hunyuan-dense") -> "translation"
                else -> null
            }
        }
    }
}
