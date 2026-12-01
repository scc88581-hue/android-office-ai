package com.tools123.epubreader.ui.reader

import android.content.Context
import android.icu.lang.UScript
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Shared on-disk cache for the four canvases and PDF export. Call on an I/O thread. */
internal class PdfUiFonts(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.noBackupFilesDir, "pdf-ui-fonts")

    private data class Face(val row: JSONObject, val ranges: IntArray) {
        fun covers(cp: Int): Boolean {
            val index = ranges.binarySearch(cp)
            return index >= 0 || index.inv().and(1) == 1
        }
        fun matchesScript(script: String): Boolean {
            val tags = row.getJSONArray("scripts")
            return (0 until tags.length()).any {
                when (val tag = tags.getString(it)) {
                    "Hans", "Hant" -> script == "Hani"
                    "Jpan" -> script == "Hira" || script == "Kana"
                    "Kore" -> script == "Hang"
                    else -> tag == script
                }
            }
        }
    }

    private val catalog: Map<String, Face> by lazy {
        synchronized(catalogLock) {
            sharedCatalog ?: run {
                val array = app.assets.open("craft/fonts/coverage.json").bufferedReader().use { JSONArray(it.readText()) }
                (0 until array.length()).map { array.getJSONObject(it) }.associate { row ->
                    val ranges = row.remove("ranges") as JSONArray
                    row.getString("file") to Face(row, IntArray(ranges.length()) { ranges.getInt(it) })
                }.also { sharedCatalog = it }
            }
        }
    }

    private val bundled by lazy { app.assets.list("craft/fonts").orEmpty().toSet() }

    fun serve(path: String): WebResourceResponse {
        val face = catalog[path] ?: return WebResourceResponse("text/plain", "UTF-8", 404, "Unknown font", emptyMap(), null)
        return try {
            val stream = if (path in bundled) app.assets.open("craft/fonts/$path") else file(face).inputStream()
            WebResourceResponse("application/octet-stream", null, stream)
        } catch (e: IOException) {
            Log.w("CraftFonts", "Optional font unavailable: $path", e)
            WebResourceResponse("text/plain", "UTF-8", 503, "Font unavailable", emptyMap(), null)
        }
    }

    /** PDFBox can use TrueType outlines, so try matching TTFs before OpenType/CFF faces. */
    fun filesForCodePoint(codePoint: Int): Sequence<File> {
        val script = UScript.getShortName(UScript.getScript(codePoint))
        val candidates = catalog.values.filter { it.covers(codePoint) && it.row.getString("style") == "Regular" }
            .sortedWith(compareBy<Face> { !it.row.getString("file").endsWith(".ttf") }
                .thenBy { !it.matchesScript(script) }
                .thenBy { it.row.getString("file") !in bundled }.thenBy { it.row.getInt("bytes") })
        return candidates.asSequence().mapNotNull {
            try { file(it) } catch (_: IOException) { null }
        }
    }

    private fun file(face: Face): File {
        val row = face.row
        val hash = row.getString("sha256")
        val name = row.getString("file")
        val target = File(directory, hash)
        synchronized(locks.computeIfAbsent(hash) { Any() }) {
            if (target.isFile && verified[hash] == target.lastModified() &&
                target.length() == row.getLong("bytes")) return target
            if ((retryAfter[hash] ?: 0L) > SystemClock.elapsedRealtime()) throw IOException("Download is cooling down")
            try {
                if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create font cache")
                if (name !in bundled) {
                    val license = File(directory, "$hash.OFL.txt")
                    val licenseHash = row.getString("licenseSha256")
                    if (!matches(license, licenseHash)) {
                        fetch(row, "licenseFile", "upstreamLicense", license, licenseHash, 128 * 1024)
                    }
                }
                if (!matches(target, hash)) {
                    if (name in bundled) {
                        app.assets.open("craft/fonts/$name").use { store(it, target, hash, MAX_FONT_BYTES) }
                    } else {
                        fetch(row, "file", "upstream", target, hash, MAX_FONT_BYTES)
                    }
                }
                verified[hash] = target.lastModified()
                retryAfter.remove(hash)
                return target
            } catch (e: IOException) {
                retryAfter[hash] = SystemClock.elapsedRealtime() + 30_000L
                throw e
            }
        }
    }

    private fun fetch(row: JSONObject, nameKey: String, upstreamKey: String, target: File, hash: String, limit: Int) {
        if (SystemClock.elapsedRealtime() < networkRetryAfter) throw IOException("Font hosts unreachable")
        // Both URLs are from the APK catalog; downloaded bytes must match its digest.
        val mirror = if (row.optString("repo") == "google") GOOGLE_MIRROR else MIRROR
        val paths = buildList {
            add("https://www.nibfox.com/fonts/" + Uri.encode(row.getString(nameKey), "/"))
            if (row.optString("repo") != "hanazono") add(mirror + Uri.encode(row.getString(upstreamKey), "/"))
        }
        for ((index, address) in paths.withIndex()) {
            val connection = URL(address).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 8000
                connection.readTimeout = 20000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "NibFox-Android/1.0")
                if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.use { store(it, target, hash, limit) }
                return
            } catch (e: IOException) {
                if (index == paths.lastIndex) {
                    if (e is java.net.UnknownHostException || e is java.net.ConnectException ||
                        e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException) {
                        networkRetryAfter = SystemClock.elapsedRealtime() + 30_000L
                    }
                    throw e
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun store(input: InputStream, target: File, hash: String, limit: Int) {
        val tmp = File.createTempFile("font-", ".part", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            tmp.outputStream().use { out ->
                val buffer = ByteArray(32768)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IOException("Font resource too large")
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            if (!digest.digest().contentEquals(hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray())) throw IOException("SHA-256 mismatch")
            if (!tmp.renameTo(target)) throw IOException("Cannot install font resource")
        } finally {
            tmp.delete()
        }
    }

    private fun matches(file: File, hash: String): Boolean {
        if (!file.isFile) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32768)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().contentEquals(hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }

    private companion object {
        const val MAX_FONT_BYTES = 48 * 1024 * 1024
        const val MIRROR = "https://raw.githubusercontent.com/storytold/craft-fonts/16bbfc3d451fad51971ca3f2a28c1e69e279b67c/"
        const val GOOGLE_MIRROR = "https://raw.githubusercontent.com/google/fonts/5026800714d07231937d92eb4cceabf06e05d74e/"
        val locks = ConcurrentHashMap<String, Any>()
        val retryAfter = ConcurrentHashMap<String, Long>()
        val verified = ConcurrentHashMap<String, Long>()
        val catalogLock = Any()
        @Volatile var networkRetryAfter = 0L
        var sharedCatalog: Map<String, Face>? = null
    }
}
