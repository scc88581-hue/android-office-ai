package com.tools123.epubreader.data.document.office

import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.floor

data class OfficePage(
    val width: Float,
    val height: Float,
    val marks: List<OfficeMark>,
)

sealed class OfficeMark

data class OfficeBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fill: Int? = null,
    val stroke: Int? = null,
    val rotation: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
) : OfficeMark()

data class OfficeGlyphs(
    val text: String,
    val x: Float,
    val baseline: Float,
    val size: Float,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val color: Int = OfficeDraw.BLACK,
    val rotation: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val clipLeft: Float? = null,
    val clipTop: Float? = null,
    val clipRight: Float? = null,
    val clipBottom: Float? = null,
) : OfficeMark()

class OfficePicture(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val bytes: ByteArray,
    val rotation: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
) : OfficeMark()

internal object OfficeDraw {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val GRID = 0xFFB0B0B0.toInt()

    fun twips(value: Long): Float = value / 20f

    fun emu(value: Long): Float = value / 12700f

    fun columnPoints(width: Double): Float {
        val pixels = floor(((256.0 * width + floor(128.0 / 7.0)) / 256.0) * 7.0)
        return (pixels * 72.0 / 96.0).toFloat()
    }

    fun rgb(raw: String?): Int? {
        val hex = raw?.trim()?.removePrefix("#").orEmpty()
        if (hex.length != 6 && hex.length != 8) return null
        if (hex.any { it.digitToIntOrNull(16) == null }) return null
        val bits = hex.toLong(16)
        return (if (hex.length == 6) 0xFF000000L or bits else bits).toInt()
    }

    fun wide(ch: Char): Boolean {
        val code = ch.code
        return code in 0x1100..0x115F ||
            code in 0x2E80..0xA4CF ||
            code in 0xAC00..0xD7A3 ||
            code in 0xF900..0xFAFF ||
            code in 0xFE10..0xFE6F ||
            code in 0xFF00..0xFF60 ||
            code in 0xFFE0..0xFFE6
    }

    fun width(text: String, size: Float): Float {
        var total = 0f
        for (ch in text) {
            total += when {
                ch == ' ' || ch == '\u00A0' -> size * 0.33f
                wide(ch) -> size
                else -> size * 0.5f
            }
        }
        return total
    }
}

internal fun XmlElem.kid(tag: String): XmlElem? = children().firstOrNull { it.tagName() == tag }

internal fun XmlElem.kids(tag: String): List<XmlElem> = children().filter { it.tagName() == tag }

internal fun XmlElem.attrAny(vararg names: String): String {
    for (name in names) {
        val value = attr(name)
        if (value.isNotBlank()) return value
    }
    return ""
}

internal fun XmlElem.flag(tag: String): Boolean {
    val node = kid(tag) ?: return false
    val value = node.attrAny("w:val", "val")
    return value.isEmpty() || value == "1" || value.equals("true", ignoreCase = true) || value == "on"
}

internal object OfficeZip {
    fun <T> open(source: File, block: (ZipFile) -> T): T {
        val zip = ZipFile(source)
        try {
            return block(zip)
        } finally {
            runCatching { zip.close() }
        }
    }

    fun text(zip: ZipFile, name: String): String? {
        val entry = zip.getEntry(name) ?: return null
        return runCatching {
            zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
    }

    fun bytes(zip: ZipFile, name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        return runCatching { zip.getInputStream(entry).use { it.readBytes() } }.getOrNull()
    }

    fun xml(text: String): XmlElem = XmlParse.parse(text) ?: LenientXml.parse(text) ?: XmlElem("")

    /**
     * Reads a part into the tree without holding its XML text, which is what makes a large
     * document.xml cheap. A part the strict reader refuses falls back to the lenient one.
     */
    fun parse(zip: ZipFile, name: String): XmlElem? {
        val entry = zip.getEntry(name) ?: return null
        val streamed = runCatching {
            zip.getInputStream(entry).use { XmlParse.parse(BufferedInputStream(it)) }
        }.getOrNull()
        if (streamed != null) return streamed
        val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }.getOrNull()
            ?: return null
        return LenientXml.parse(bytes) ?: XmlElem("")
    }

    fun rels(xml: String): Map<String, String> {
        if (xml.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (node in OfficeZip.xml(xml).getElementsByTag("Relationship")) {
            val id = node.attr("Id")
            val target = node.attr("Target")
            if (id.isNotBlank() && target.isNotBlank()) out[id] = target
        }
        return out
    }

    fun resolve(partName: String, target: String): String? {
        val cleaned = target.removePrefix("./").replace('\\', '/')
        if (cleaned.isBlank() || cleaned.contains(':')) return null
        val stack = if (cleaned.startsWith("/")) {
            mutableListOf()
        } else {
            partName.split('/').dropLast(1).toMutableList()
        }
        for (part in cleaned.trimStart('/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isEmpty()) return null else stack.removeAt(stack.lastIndex)
                else -> stack += part
            }
        }
        return stack.joinToString("/").takeIf { it.isNotBlank() }
    }
}
