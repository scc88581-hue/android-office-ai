package com.tools123.epubreader.data.repo

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import com.tools123.epubreader.data.db.BookEntity
import java.io.File

/** Index the descriptor actually granted by the provider. Never trust provider-supplied _data. */
internal object LibrarySources {
    fun local(context: Context, uri: Uri): File? = runCatching {
        val roots = context.getExternalFilesDirs(null).filterNotNull().mapNotNull {
            it.canonicalPath.substringBefore("/Android/data/", "").takeIf(String::isNotBlank)?.let(::File)
        } + Environment.getExternalStorageDirectory().canonicalFile
        fun readable(candidate: File?): File? = candidate?.canonicalFile?.takeIf { file ->
            file.isFile && file.canRead() && roots.any { file.toPath().startsWith(it.toPath()) }
        }
        if (uri.scheme == "file") return readable(uri.path?.let(::File))
        if (uri.scheme != "content") return null
        context.contentResolver.openFileDescriptor(uri, "r")?.use {
            readable(File(Os.readlink("/proc/self/fd/" + it.fd)))?.let { file -> return file }
        }
        when (uri.authority) {
            "com.android.externalstorage.documents" -> {
                val id = android.provider.DocumentsContract.getDocumentId(uri)
                val volume = id.substringBefore(':')
                val root = if (volume.equals("primary", true)) Environment.getExternalStorageDirectory()
                    else roots.firstOrNull { it.name.equals(volume, true) }
                root?.let { readable(File(it, id.substringAfter(':'))) }
            }
            "media" -> context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
                if (it.moveToFirst()) readable(it.getString(0)?.let(::File)) else null
            }
            else -> null
        }
    }.getOrNull()

    fun uriCache(context: Context, uri: Uri, name: String): File {
        val id = java.util.UUID.nameUUIDFromBytes(uri.toString().toByteArray())
        val extension = name.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,12}")) } ?: "bin"
        return File(context.cacheDir, "document-inputs/$id.$extension")
    }

    fun remember(context: Context, uri: Uri, file: File) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.getSharedPreferences("library_source_uris", Context.MODE_PRIVATE).edit().putString(file.path, uri.toString()).apply()
    }

    @Synchronized fun restoreInput(context: Context, book: BookEntity) {
        val file = File(book.filePath)
        if (file.isFile || file.parentFile?.canonicalFile != File(context.cacheDir, "document-inputs").canonicalFile) return
        val uri = context.getSharedPreferences("library_source_uris", Context.MODE_PRIVATE).getString(file.path, null) ?: return
        file.parentFile!!.mkdirs()
        val tmp = File.createTempFile("read-", ".part", file.parentFile)
        try {
            requireNotNull(context.contentResolver.openInputStream(Uri.parse(uri))).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            check(tmp.renameTo(file))
        } finally { tmp.delete() }
    }

    /** Publish completed creations/conversions only. MediaStore allocates collision-safe names. */
    fun publish(context: Context, input: File, name: String): File {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, File(name).name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NibFox/" + input.extension.uppercase().filter(Char::isLetterOrDigit))
            put(MediaStore.MediaColumns.MIME_TYPE, android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(input.extension.lowercase()) ?: "application/octet-stream")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output -> input.inputStream().use { it.copyTo(output) } }
            val file = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)!!.use {
                check(it.moveToFirst()); File(it.getString(0))
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
            return local(context, uri) ?: file.takeIf { it.isFile } ?: error("Cannot reopen saved document")
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }
}
