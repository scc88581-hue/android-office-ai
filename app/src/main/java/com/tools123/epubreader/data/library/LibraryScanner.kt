package com.tools123.epubreader.data.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import com.tools123.epubreader.data.repo.BookImporter
import com.tools123.epubreader.data.repo.LibrarySources
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.repo.BookRepository
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LibraryScanner(
    private val context: Context,
    private val importer: BookImporter,
    private val books: BookRepository,
) {
    data class ScanResult(val added: Int, val failed: Int)

    suspend fun importNew(onAdded: suspend () -> Unit = {}): ScanResult = withContext(Dispatchers.IO) {
        val documents = queryDocuments()
        val indexed = books.books()
        repairGenericTitles(documents, indexed)
        val indexedPaths = indexed.mapTo(hashSetOf()) { it.filePath }
        val indexedIds = indexed.mapTo(hashSetOf()) { it.id }
        var added = 0
        var failed = 0
        for (hit in documents) {
            if (hit.name.endsWith(".zip", ignoreCase = true)) continue
            currentCoroutineContext().ensureActive()
            val path = hit.sourcePath
            if (path in indexedPaths || LibrarySources.uriCache(context, hit.uri, hit.name).path in indexedPaths) continue
            val outcome = try {
                importer.importFromUri(hit.uri, hit.name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                failed++
                null
            }
            if (outcome == null) continue
            indexedPaths += outcome.book.filePath
            if (!indexedIds.add(outcome.book.id)) continue
            added += 1
            onAdded()
        }
        ScanResult(added, failed)
    }

    private suspend fun repairGenericTitles(documents: List<Hit>, indexed: List<BookEntity>) {
        val generic = indexed.mapNotNull { book ->
            if (book.title != "book") return@mapNotNull null
            val size = File(book.filePath).takeIf { it.isFile }?.length() ?: return@mapNotNull null
            book.id to size
        }
        if (generic.isEmpty()) return
        val hits = documents.map { MediaIndex.documentTitle(it.name) to it.size }
        MediaIndex.titlesToRepair(generic, hits).forEach { (id, title) ->
            books.rename(id, title)
        }
    }

    private suspend fun queryDocuments(): List<Hit> {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }
        val hits = linkedMapOf<String, Hit>()
        collectDocuments(collection, hits)
        return hits.values.sortedWith(compareBy<Hit> { MediaIndex.scanPriority(it.path) }.thenByDescending { it.modified })
    }

    private suspend fun collectDocuments(collection: Uri, into: MutableMap<String, Hit>) {
        val projection = mutableListOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
        )
        val relative = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        if (relative) projection += MediaStore.Files.FileColumns.RELATIVE_PATH
        val extensionClause = MediaIndex.DOCUMENT_EXTENSIONS.joinToString(" OR ") {
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        }
        val mimeClause = "${MediaStore.Files.FileColumns.MIME_TYPE} IN (${MediaIndex.DOCUMENT_MIMES.joinToString(",") { "?" }})"
        val selection = buildString {
            append("($extensionClause OR $mimeClause)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(" AND ${MediaStore.MediaColumns.IS_PENDING} = 0")
            }
        }
        val args = MediaIndex.DOCUMENT_EXTENSIONS.map { "%.$it" } + MediaIndex.DOCUMENT_MIMES
        val cursor = checkNotNull(query(collection, projection.toTypedArray(), selection, args.toTypedArray()))
        cursor.use { rows ->
            val pathCol = rows.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
            val idCol = rows.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = rows.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val sizeCol = rows.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            val modifiedCol = rows.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val mimeCol = rows.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
            val relativeCol = if (relative) rows.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH) else -1
            while (rows.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val name = rows.getString(nameCol).orEmpty()
                val path = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
                val mime = if (mimeCol >= 0) rows.getString(mimeCol) else null
                if (MediaIndex.skip(name, path) || !MediaIndex.wantsDocument(name, mime)) continue
                val id = rows.getLong(idCol)
                val size = if (sizeCol >= 0 && !rows.isNull(sizeCol)) rows.getLong(sizeCol) else 0L
                if (size <= 0L) continue
                val modified = if (modifiedCol >= 0 && !rows.isNull(modifiedCol)) rows.getLong(modifiedCol) else 0L
                val uri = ContentUris.withAppendedId(collection, id)
                into[uri.toString()] = Hit(uri, name, size, modified, path, rows.getString(pathCol))
            }
        }
    }

    private fun query(collection: Uri, projection: Array<String>, selection: String, args: Array<String>? = null) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val bundle = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                if (args != null) putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
                }
            }
            context.contentResolver.query(collection, projection, bundle, null)
        } else {
            context.contentResolver.query(collection, projection, selection, args, null)
        }

    private data class Hit(val uri: Uri, val name: String, val size: Long, val modified: Long, val path: String, val sourcePath: String?)
}
