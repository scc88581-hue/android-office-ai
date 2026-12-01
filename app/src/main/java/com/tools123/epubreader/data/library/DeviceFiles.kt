package com.tools123.epubreader.data.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import com.tools123.epubreader.data.document.BookFormat
import java.io.File

data class DeviceFile(
    val key: String,
    val name: String,
    val size: Long,
    val modifiedMillis: Long,
    val folder: String,
    val format: BookFormat,
    val path: String?,
    val uri: String,
)

object DeviceFiles {

    fun list(context: Context, formats: Set<BookFormat>): List<DeviceFile> {
        val found = linkedMapOf<String, DeviceFile>()
        if (Environment.isExternalStorageManager()) {
            val root = Environment.getExternalStorageDirectory()
            DeviceFileWalk.files(root, formats).forEach { walked ->
                val file = walked.file
                val path = file.absolutePath
                found[path] = DeviceFile(
                    key = path,
                    name = file.name,
                    size = file.length(),
                    modifiedMillis = file.lastModified(),
                    folder = file.parentFile?.name.orEmpty(),
                    format = walked.format,
                    path = path,
                    uri = Uri.fromFile(file).toString(),
                )
            }
        }
        queryStore(context, formats, found)
        return found.values.sortedByDescending { it.modifiedMillis }
    }

    private fun queryStore(context: Context, formats: Set<BookFormat>, into: MutableMap<String, DeviceFile>) {
        if (formats.isEmpty()) return
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATA,
        )
        val extensions = formats.map { it.storageExtension }
        val extensionClause = extensions.joinToString(" OR ") {
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        }
        val selection = "($extensionClause) AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val args = extensions.map { "%.$it" }.toTypedArray()
        val cursor = runCatching { query(context, collection, projection, selection, args) }.getOrNull() ?: return
        cursor.use { rows ->
            val idCol = rows.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = rows.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val sizeCol = rows.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            val modifiedCol = rows.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val relativeCol = rows.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
            val dataCol = rows.getColumnIndex(MediaStore.MediaColumns.DATA)
            while (rows.moveToNext()) {
                val name = rows.getString(nameCol).orEmpty()
                val format = DeviceFileWalk.formatOf(name, formats) ?: continue
                val path = if (dataCol >= 0) rows.getString(dataCol) else null
                val relative = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
                if (MediaIndex.skip(name, relative)) continue
                val size = if (sizeCol >= 0 && !rows.isNull(sizeCol)) rows.getLong(sizeCol) else 0L
                if (size <= 0L) continue
                val readable = path?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
                val key = readable?.absolutePath ?: ContentUris.withAppendedId(collection, rows.getLong(idCol)).toString()
                if (key in into) continue
                val modifiedSeconds = if (modifiedCol >= 0 && !rows.isNull(modifiedCol)) rows.getLong(modifiedCol) else 0L
                val folder = relative.trim('/').substringAfterLast('/').ifBlank {
                    readable?.parentFile?.name.orEmpty()
                }
                into[key] = DeviceFile(
                    key = key,
                    name = name,
                    size = size,
                    modifiedMillis = modifiedSeconds * 1000L,
                    folder = folder,
                    format = format,
                    path = readable?.absolutePath,
                    uri = readable?.let { Uri.fromFile(it).toString() }
                        ?: ContentUris.withAppendedId(collection, rows.getLong(idCol)).toString(),
                )
            }
        }
    }

    private fun query(
        context: Context,
        collection: Uri,
        projection: Array<String>,
        selection: String,
        args: Array<String>?,
    ) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val bundle = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (args != null) putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
        }
        context.contentResolver.query(collection, projection, bundle, null)
    } else {
        context.contentResolver.query(collection, projection, selection, args, null)
    }
}
