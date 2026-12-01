package com.tools123.epubreader.ui.reader

/** Estimates are a preload budget, not a claim about any document's actual memory usage. */
internal object CraftMemoryPolicy {
    const val ENGINE_BUDGET = 256L * 1024 * 1024
    fun reserve(total: Long, threshold: Long): Long = maxOf(1024L * 1024 * 1024, total / 8, threshold * 2)
    fun canKeepFour(available: Long, total: Long, threshold: Long, lowMemory: Boolean,
                    lowRam: Boolean, is64Bit: Boolean, residentEngines: Int): Boolean =
        !lowMemory && !lowRam && is64Bit &&
            available >= reserve(total, threshold) + (4 - residentEngines.coerceIn(0, 4)) * ENGINE_BUDGET
}
