package com.tools123.epubreader.data.pdf

import kotlin.math.roundToInt

object ImagePdfOrder {

    fun <T> move(items: List<T>, from: Int, delta: Int): List<T> = relocate(items, from, from + delta)

    fun <T> relocate(items: List<T>, from: Int, to: Int): List<T> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        val next = items.toMutableList()
        val item = next.removeAt(from)
        next.add(to, item)
        return next
    }

    fun dropIndex(from: Int, count: Int, offsetY: Float, itemSpan: Float): Int {
        if (count <= 0 || from !in 0 until count || itemSpan <= 0f) return from.coerceAtLeast(0)
        val shift = (offsetY / itemSpan).roundToInt()
        return (from + shift).coerceIn(0, count - 1)
    }

    fun baseName(raw: String): String? {
        var cleaned = raw.trim()
        if (cleaned.endsWith(".pdf", ignoreCase = true)) {
            cleaned = cleaned.dropLast(4).trim()
        }
        cleaned = cleaned.replace(Regex("""[\\/:*?"<>|]"""), "_").trim('.', ' ')
        return cleaned.ifBlank { null }
    }
}
