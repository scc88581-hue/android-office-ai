package com.tools123.epubreader.core

object NeighbourContext {

    private const val RADIUS = 160

    fun of(before: String?, after: String?, radius: Int = RADIUS): String? {
        val previous = before?.trim()?.takeIf { it.isNotEmpty() }?.let { "前：" + it.take(radius) }
        val next = after?.trim()?.takeIf { it.isNotEmpty() }?.let { "后：" + it.take(radius) }
        return listOfNotNull(previous, next).joinToString("\n").takeIf { it.isNotEmpty() }
    }

    fun attach(units: List<TranslateUnit>, radius: Int = RADIUS): List<TranslateUnit> =
        units.mapIndexed { index, unit ->
            val neighbours = of(units.getOrNull(index - 1)?.text, units.getOrNull(index + 1)?.text, radius)
                ?: return@mapIndexed unit
            val merged = listOfNotNull(unit.context?.takeIf { it.isNotBlank() }, neighbours)
                .joinToString("\n")
            unit.copy(context = merged)
        }
}
