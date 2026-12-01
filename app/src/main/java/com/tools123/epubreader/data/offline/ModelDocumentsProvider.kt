package com.tools123.epubreader.data.offline

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.widget.Toast
import java.io.File
import java.io.FileNotFoundException

/** Exposes only model storage to the system file manager, never other app data. */
class ModelDocumentsProvider : DocumentsProvider() {
    override fun onCreate() = true
    private fun root() = ModelStorage.root(requireNotNull(context))
    private fun resolve(id: String): File {
        val root = root().canonicalFile
        val file = if (id == "models") root else {
            if (!id.startsWith("models/")) throw FileNotFoundException("Invalid model path")
            File(root, id.removePrefix("models/")).canonicalFile
        }
        if (file != root && !file.path.startsWith(root.path + File.separator)) throw FileNotFoundException("Invalid model path")
        return file
    }
    private fun id(file: File): String = if (file == root()) "models" else "models/" + file.relativeTo(root()).invariantSeparatorsPath
    override fun queryRoots(projection: Array<out String>?): Cursor {
        val columns = projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES)
        return MatrixCursor(columns).apply {
            val values = mapOf<String, Any>(Root.COLUMN_ROOT_ID to "models", Root.COLUMN_DOCUMENT_ID to "models", Root.COLUMN_TITLE to "Tools123 模型", Root.COLUMN_FLAGS to Root.FLAG_LOCAL_ONLY, Root.COLUMN_MIME_TYPES to "*/*", Root.COLUMN_AVAILABLE_BYTES to root().usableSpace)
            addRow(columns.map { values[it] })
        }
    }
    private fun cursor(projection: Array<out String>?) = MatrixCursor(projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED))
    private fun add(cursor: MatrixCursor, file: File) {
        val values = mapOf<String, Any>(Document.COLUMN_DOCUMENT_ID to id(file), Document.COLUMN_DISPLAY_NAME to file.name,
            Document.COLUMN_MIME_TYPE to if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream",
            Document.COLUMN_FLAGS to 0, Document.COLUMN_SIZE to file.length(), Document.COLUMN_LAST_MODIFIED to file.lastModified())
        cursor.addRow(cursor.columnNames.map { values[it] })
    }
    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = cursor(projection).apply {
        val file = resolve(documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        add(this, file)
    }
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor = cursor(projection).apply {
        resolve(parentDocumentId).listFiles()?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name })?.forEach { add(this, it) }
    }
    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        // Read-only browsing avoids replacing a file while native inference is using it.
        if (mode != "r") throw FileNotFoundException("Read only")
        return ParcelFileDescriptor.open(resolve(documentId), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = resolve(documentId).path.startsWith(resolve(parentDocumentId).path + File.separator)

    companion object {
        fun openDirectory(context: Context) {
            val authority = context.packageName + ".models"
            val uri = DocumentsContract.buildDocumentUri(authority, "models")
            val browse = Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildRootUri(authority, "models"), "vnd.android.document/root")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try { context.startActivity(browse) } catch (_: android.content.ActivityNotFoundException) {
                try {
                    context.startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(context, "未找到系统文件管理器", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
