package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.data.web.WebPiece
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val BRIDGE_NAME = "Tools123Bridge"

/**
 * One batch of page words, exactly as the page translator asked for them.
 *
 * The translator sends the text of each unit as a plain array of strings and
 * keeps no id of its own: the position a string sits at is its identity, and an
 * answer goes back under the same position. The translator counts segments from
 * one, so the piece ids here are those one-based positions.
 */
data class WebBatch(
    val requestId: String,
    val pieces: List<WebPiece>,
)

/**
 * The options the page translator runs with, read from the reader's settings.
 *
 * Field names match the options of the vendored translator (`PageTranslatorOptions`),
 * which makes this object the app side of that contract.
 */
data class WebTranslateConfig(
    /** A real language tag, because the page script judges a unit by its language. */
    val target: String = "zh-CN",
    val displayMode: String = DISPLAY_TRANSLATION,
    val scope: String = "screen",
    val bilingualStyle: String = "blend",
    /** 'kai' needs a font file inside the page script; 'inherit' follows the page. */
    val translationFont: String = "inherit",
    val paragraphInterleave: Boolean = false,
    /**
     * 带样式翻译 makes the model carry `{{1}}`-style placeholders through the text so the
     * 译文 keeps the page's bold/link spans. A 1.8B model on the phone drops or reorders
     * them often enough that plain text is the honest default; a text model can switch it on.
     */
    val richText: Boolean = false,
    /** 通读全文: one whole-page overview from the model, put into every batch. */
    val pageContext: Boolean = false,
    /** Languages the reader already reads, so their words are left alone. */
    val skipLanguages: List<String> = emptyList(),
    /** What the page shows where a batch could not be answered. */
    val errorText: String = "",
) {
    fun toJson(): String = buildJsonObject {
        put("source", SOURCE_AUTO)
        put("target", target)
        put("displayMode", displayMode)
        put("scope", scope)
        put("bilingualStyle", bilingualStyle)
        put("translationFont", translationFont)
        put("paragraphInterleave", paragraphInterleave)
        put("richText", richText)
        put("pageContext", pageContext)
        put("skipLanguages", buildJsonArray { skipLanguages.forEach { add(JsonPrimitive(it)) } })
        put("errorText", errorText)
    }.toString()

    companion object {
        const val SOURCE_AUTO = "auto"
        const val DISPLAY_BILINGUAL = "bilingual"
        const val DISPLAY_TRANSLATION = "translation"
        const val DISPLAY_ORIGINAL = "original"
    }
}

object WebPieces {

    const val MAX_ITEMS = 60
    const val MAX_ITEM_CHARS = 1200
    const val MAX_TOTAL_CHARS = 12_000
    const val MAX_CONTEXT_CHARS = 400
    const val MAX_REQUEST_ID_CHARS = 32

    const val MIN_ITEM_CHARS = 2

    private val LETTER = Regex("\\p{L}")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Reads the `string[]` one batch carries, with the page behind it.
     *
     * The page title names the site the words come from, which is what tells a
     * small model whether "Star" is a repository or a review. A word-run too long
     * for one model call, or one with no letters in it, is left out on its own:
     * the batch keeps its shape, so the answers still land on the words they were
     * asked for.
     */
    fun parseBatch(itemsJson: String?, page: WebPage?): List<WebPiece> {
        if (itemsJson.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(itemsJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val background = page?.background()?.take(MAX_CONTEXT_CHARS)
        val pieces = ArrayList<WebPiece>()
        var total = 0
        for (index in array.indices) {
            if (pieces.size >= MAX_ITEMS) break
            val source = (array[index] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                ?.takeIf { it.length in MIN_ITEM_CHARS..MAX_ITEM_CHARS && LETTER.containsMatchIn(it) }
                ?: continue
            if (total + source.length > MAX_TOTAL_CHARS) break
            total += source.length
            val context = background?.takeIf { it != source }
            pieces += WebPiece(id = (index + 1).toString(), source = source, context = context)
        }
        return pieces
    }

    /** Return harmless filtered text unchanged so its JS request cannot wait forever. */
    fun skippedOriginals(itemsJson: String): Map<String, String> {
        val array = runCatching { json.parseToJsonElement(itemsJson) as? JsonArray }.getOrNull() ?: return emptyMap()
        return array.take(MAX_ITEMS).mapIndexedNotNull { index, item ->
            val text = (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapIndexedNotNull null
            if (text.length <= MAX_ITEM_CHARS && (text.trim().length < MIN_ITEM_CHARS || !LETTER.containsMatchIn(text)))
                (index + 1).toString() to text else null
        }.toMap()
    }

    /** Reads the `{title, host, count}` the page script describes a batch with. */
    fun parsePage(contextJson: String?): WebPage? {
        if (contextJson.isNullOrBlank()) return null
        val row = runCatching { json.parseToJsonElement(contextJson) as? JsonObject }.getOrNull() ?: return null
        return WebPage(row.text("title"), row.text("host"))
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}

/** What a batch was taken out of. */
data class WebPage(val title: String?, val host: String?) {

    fun background(): String = listOfNotNull(title, host).joinToString(" · ")
}

/**
 * The part of a partial answer the page has not been shown yet.
 *
 * The phone's model reports the whole of a word-run each time it writes more of it, while the page
 * appends what it is given. So only the tail is sent. When the model takes back something it had
 * already written there is no tail to send: the final answer for that word-run puts the page right.
 */
internal fun streamDelta(previous: String?, next: String): String? {
    if (previous == null) return next.ifEmpty { null }
    if (!next.startsWith(previous)) return null
    return next.substring(previous.length).ifEmpty { null }
}

/**
 * The answers the page still needs a final render for.
 *
 * A word-run is answered twice when the engine reports it as soon as it is decoded and again when
 * the whole batch ends. The page renders each run once: re-sending it would redo the work of
 * laying out the gloss and could re-run the "already in this language" check.
 */
internal fun finalAnswers(finalized: MutableSet<String>, answers: Map<String, String>): Map<String, String> =
    answers.filterKeys { finalized.add(it) }

class RequestWindow(
    private val limit: Int = 40,
    private val windowMs: Long = 10_000,
) {
    private var openedAt = 0L
    private var calls = 0

    fun allow(nowMs: Long): Boolean {
        if (nowMs - openedAt >= windowMs) {
            openedAt = nowMs
            calls = 0
        }
        if (calls >= limit) return false
        calls++
        return true
    }
}
