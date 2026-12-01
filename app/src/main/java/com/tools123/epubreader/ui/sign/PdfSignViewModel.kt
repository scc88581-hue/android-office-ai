package com.tools123.epubreader.ui.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.tools123.epubreader.data.library.DeviceFile
import com.tools123.epubreader.data.pdf.PdfStamp
import com.tools123.epubreader.ui.reader.CraftTools
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.replyBytes
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Why the document cannot be shown, so the page can say something more useful than a blank frame. */
enum class SignBlocked { UNREADABLE, LOCKED }

/**
 * One signature sitting on a page.
 *
 * Position and size are fractions of the visible page, which is what lets the same numbers drive the
 * picture on screen and the stamp in the PDF: the page size and its rotation never reach the UI.
 */
data class SignMark(
    val id: Int,
    /** Zero based page index. */
    val page: Int,
    /** Left edge as a fraction of the visible page width. */
    val left: Float,
    /** Top edge as a fraction of the visible page height. */
    val top: Float,
    val width: Float,
    val height: Float,
    /** The PNG that goes into the PDF. */
    val png: ByteArray,
    /** The same picture as a bitmap, for drawing it on the page. */
    val ink: Bitmap,
)

data class SignUiState(
    val loading: Boolean = true,
    val blocked: SignBlocked? = null,
    val pageCount: Int = 0,
    /** Page aspect, height over width, as the reader sees it. */
    val aspects: Map<Int, Float> = emptyMap(),
    /** Drawn pages, keyed by page index. */
    val pages: Map<Int, Bitmap> = emptyMap(),
    val marks: List<SignMark> = emptyList(),
    val selected: Int? = null,
)

/**
 * The signature session: one PDF opened for preview, the marks placed on it, and the pictures the page
 * shows.
 *
 * Previews use the same PdfCraft renderer as document tools. A batch owns one temporary engine;
 * the composition asks for pages through [setVisible] and never touches the document itself.
 */
class PdfSignViewModel(private val application: Context) : ViewModel() {

    private val _state = MutableStateFlow(SignUiState())
    val state: StateFlow<SignUiState> = _state.asStateFlow()

    private val executor = Executors.newSingleThreadExecutor { job -> Thread(job, "pdf-sign-render") }
    private val lock = Any()
    private val pending = ArrayDeque<Int>()
    private var draining = false
    private val failed = HashSet<Int>()
    @Volatile private var preview: File? = null
    @Volatile private var generation = 0
    private var nextId = 1

    /** The page the reader is looking at, which is where a new signature lands. */
    private var currentPage = 0

    fun load(item: DeviceFile) {
        val round = ++generation
        _state.update { it.copy(loading = true, blocked = null, pageCount = 0, pages = emptyMap()) }
        synchronized(lock) {
            pending.clear()
            failed.clear()
        }
        executor.execute {
            val source = localSource(item)
            if (source == null) {
                if (round == generation) _state.update { it.copy(loading = false, blocked = SignBlocked.UNREADABLE) }
                return@execute
            }
            try {
                val info = runBlocking { CraftTools.pdf(application, listOf(source), "info") }
                val sizes = info.getJSONArray("sizes")
                val aspects = (0 until sizes.length()).associateWith { i ->
                    sizes.getJSONArray(i).let { (it.getDouble(1) / it.getDouble(0).coerceAtLeast(1.0)).toFloat() }
                }
                if (round != generation) return@execute
                preview = source
                _state.update { it.copy(loading = false, blocked = null, pageCount = sizes.length(), aspects = aspects) }
            } catch (e: Exception) {
                Log.e("CraftReader", "Signature preview failed", e)
                val blocked = if (e.message.orEmpty().contains("password", ignoreCase = true)) SignBlocked.LOCKED else SignBlocked.UNREADABLE
                if (round == generation) _state.update { it.copy(loading = false, blocked = blocked) }
            }
        }
    }

    /** Says which pages are on screen, in the list the reader is scrolling, and how wide they are drawn. */
    fun setVisible(start: Int, end: Int, widthPx: Int) {
        val current = _state.value
        if (widthPx <= 0 || current.pageCount <= 0) return
        val first = start.coerceIn(0, current.pageCount - 1)
        val last = end.coerceIn(first, current.pageCount - 1)
        currentPage = first
        val keep = (first - KEEP)..(last + KEEP)
        _state.update { running ->
            val kept = running.pages.filterKeys { it in keep }
            if (kept.size == running.pages.size) running else running.copy(pages = kept)
        }
        val drawn = _state.value.pages.keys
        synchronized(lock) {
            pending.clear()
            for (index in nearestFirst(first, last, current.pageCount)) {
                if (index in drawn || index in failed) continue
                pending.addLast(index)
            }
            if (pending.isEmpty() || draining) return
            draining = true
        }
        executor.execute { drain(widthPx) }
    }

    /** Puts a fresh signature in the middle of the page the reader is looking at, and selects it. */
    fun addMark(ink: SignatureInk) {
        val bitmap = BitmapFactory.decodeByteArray(ink.png, 0, ink.png.size) ?: return
        _state.update { current ->
            if (current.marks.size >= MAX_MARKS) return@update current
            val page = currentPage.coerceIn(0, (current.pageCount - 1).coerceAtLeast(0))
            val aspect = current.aspects[page] ?: DEFAULT_ASPECT
            var width = DEFAULT_WIDTH
            var height = width * ink.aspect / aspect
            if (height > MAX_HEIGHT) {
                height = MAX_HEIGHT
                width = height * aspect / ink.aspect.coerceAtLeast(0.01f)
            }
            val mark = SignMark(
                id = nextId++,
                page = page,
                left = (1f - width) / 2f,
                top = (1f - height) / 2f,
                width = width,
                height = height,
                png = ink.png,
                ink = bitmap,
            )
            current.copy(marks = current.marks + mark, selected = mark.id)
        }
    }

    /**
     * Moves and scales one mark. [dx] and [dy] are fractions of the page as it is displayed, [zoom] is the
     * gesture's multiplier, and the mark keeps its own proportions.
     */
    fun transformMark(id: Int, dx: Float, dy: Float, zoom: Float) {
        _state.update { current ->
            val index = current.marks.indexOfFirst { it.id == id }
            if (index < 0) return@update current
            val mark = current.marks[index]
            val width = (mark.width * zoom).coerceIn(MIN_SIZE, MAX_SIZE)
            val ratio = if (mark.width > 0f) width / mark.width else 1f
            val height = (mark.height * ratio).coerceAtMost(MAX_SIZE)
            val moved = mark.copy(
                width = width,
                height = height,
                left = (mark.left + dx).coerceIn(0f, 1f - width),
                top = (mark.top + dy).coerceIn(0f, 1f - height),
            )
            current.copy(marks = current.marks.toMutableList().also { it[index] = moved })
        }
    }

    fun selectMark(id: Int?) {
        _state.update { it.copy(selected = id) }
    }

    fun removeMark(id: Int) {
        _state.update { current ->
            val kept = current.marks.filterNot { it.id == id }
            current.copy(marks = kept, selected = if (current.selected == id) null else current.selected)
        }
    }

    /** Drops the signature that was added last, which is what the reader means by undo. */
    fun undoMark() {
        _state.update { current ->
            if (current.marks.isEmpty()) return@update current
            val last = current.marks.last()
            current.copy(
                marks = current.marks.dropLast(1),
                selected = if (current.selected == last.id) null else current.selected,
            )
        }
    }

    /** The marks as the PDF wants them: the bottom edge measured up from the bottom of the page. */
    fun pdfMarks(): List<PdfStamp.Mark> = _state.value.marks.map { mark ->
        PdfStamp.Mark(
            page = mark.page,
            left = mark.left,
            bottom = 1f - mark.top - mark.height,
            width = mark.width,
            height = mark.height,
            png = mark.png,
        )
    }

    private fun drain(widthPx: Int) {
        val source = preview ?: run { synchronized(lock) { draining = false }; return }
        val round = generation
        try { runBlocking { CraftTools.use(application, CraftEngine.PDF) { active -> while (round == generation) {
            val index = synchronized(lock) {
                val next = pending.removeFirstOrNull()
                if (next == null) draining = false
                next
            } ?: break
            val result = CraftTools.request(active, listOf(source), "render", JSONObject().put("page", index).put("width", widthPx))
            val bytes = result.replyBytes()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            // A pick that happened while this page was drawing belongs to a document the page no longer
            // shows; its picture must not land in the new one's frame.
            if (round != generation) { bitmap?.recycle(); break }
            if (bitmap == null) {
                synchronized(lock) { failed.add(index) }
                continue
            }
            _state.update { it.copy(pages = it.pages + (index to bitmap)) }
        } } } } catch (e: Exception) { Log.e("CraftReader", "Signature page rendering failed", e) }
        finally { synchronized(lock) { draining = false } }
    }

    /** Pages the reader asked for first, then the pages just outside the screen, nearest first. */
    private fun nearestFirst(first: Int, last: Int, pageCount: Int): List<Int> {
        val centre = (first + last) / 2
        val onScreen = (first..last).toSet()
        val range = ((first - KEEP)..(last + KEEP)).filter { it in 0 until pageCount }
        return onScreen.toList() + range.filter { it !in onScreen }.sortedBy { abs(it - centre) }
    }

    /**
     * A picked file can be a path the app may read or only a media URI; the local bridge needs a file, so a
     * URI is copied into the cache first.
     */
    private fun localSource(item: DeviceFile): File? {
        item.path?.let { path ->
            val file = File(path)
            if (file.isFile && file.length() > 0L) return file
        }
        val dir = File(application.cacheDir, SIGN_DIR).apply { mkdirs() }
        sweepStale(dir)
        val safe = item.name.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80).ifBlank { "document.pdf" }
        val dest = File(dir, "${System.nanoTime()}-$safe")
        return try {
            val input = application.contentResolver.openInputStream(Uri.parse(item.uri)) ?: return null
            input.use { source -> dest.outputStream().use { target -> source.copyTo(target) } }
            if (dest.length() > 0L) dest else {
                runCatching { dest.delete() }
                null
            }
        } catch (e: Exception) {
            runCatching { dest.delete() }
            null
        }
    }

    private fun sweepStale(dir: File, now: Long = System.currentTimeMillis()) {
        val cutoff = now - STALE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) runCatching { file.delete() }
        }
    }

    /**
     * Invalidates pending renders when the page closes; any current batch then releases its engine.
     */
    fun release() {
        generation++
        synchronized(lock) {
            pending.clear()
            draining = false
        }
        preview = null
    }

    override fun onCleared() {
        release()
        executor.shutdown()
    }

    companion object {
        /** Pages kept drawn just outside the screen, so a scroll does not wait for a render. */
        private const val KEEP = 2

        /** A mark this small is a smudge; this large covers the page. */
        private const val MIN_SIZE = 0.04f
        private const val MAX_SIZE = 0.96f

        /** How big a fresh signature starts, and how tall it is allowed to get. */
        private const val DEFAULT_WIDTH = 0.42f
        private const val MAX_HEIGHT = 0.7f
        private const val DEFAULT_ASPECT = 1.35f

        private const val MAX_MARKS = 24
        private const val SIGN_DIR = "pdf-sign"
        private const val STALE_MS = 60 * 60 * 1000L

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PdfSignViewModel(context.applicationContext) as T
        }
    }
}
