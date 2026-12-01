package com.tools123.epubreader.core

class ChunkPacker(
    private val maxChars: Int = 3500,
    private val maxUnits: Int = 30,
) {
    init {
        require(maxChars >= 1 && maxUnits >= 1) {
            "ChunkPacker requires maxChars >= 1 and maxUnits >= 1, but got maxChars=$maxChars, maxUnits=$maxUnits"
        }
    }

    fun pack(units: List<TranslateUnit>): List<List<TranslateUnit>> {
        val cleaned = units.mapNotNull { unit ->
            val text = unit.text.trim()
            if (text.isEmpty()) null else unit.copy(text = text)
        }
        val result = mutableListOf<List<TranslateUnit>>()
        var current = mutableListOf<TranslateUnit>()
        var currentChars = 0
        for (unit in cleaned) {
            val overChars = currentChars > maxChars
            val overUnits = current.size >= maxUnits
            if (current.isNotEmpty() && (overChars || overUnits)) {
                result += current
                current = mutableListOf()
                currentChars = 0
            }
            current += unit
            currentChars += unit.text.length
        }
        if (current.isNotEmpty()) result += current
        return result
    }
}
