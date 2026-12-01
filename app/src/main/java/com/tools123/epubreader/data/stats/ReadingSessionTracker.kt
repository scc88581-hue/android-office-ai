package com.tools123.epubreader.data.stats

import java.time.Instant
import java.time.ZoneId

class ReadingSessionTracker(
    private val clock: () -> Long,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private var running = false
    private var lastTick: Long = 0L
    private val pendingMillis = linkedMapOf<String, Long>()

    val isRunning: Boolean get() = running

    fun start(now: Long = clock()) {
        if (running) return
        running = true
        lastTick = now
    }

    fun collect(now: Long = clock()): List<Pair<String, Long>> {
        if (!running) return emptyList()
        accrue(lastTick, now)
        if (now > lastTick) lastTick = now
        return drain()
    }

    fun stop(now: Long = clock()): List<Pair<String, Long>> {
        if (!running) return emptyList()
        accrue(lastTick, now)
        running = false
        if (now > lastTick) lastTick = now
        return drain(keepRemainder = false)
    }

    private fun accrue(from: Long, to: Long) {
        var cursor = from
        while (cursor < to) {
            val day = dayOf(cursor)
            val segmentEnd = minOf(to, dayEnd(cursor))
            val elapsed = segmentEnd - cursor
            if (elapsed > 0) {
                pendingMillis[day] = (pendingMillis[day] ?: 0L) + elapsed
            }
            cursor = segmentEnd
        }
    }

    private fun dayOf(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    private fun dayEnd(millis: Long): Long =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().plusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli()

    private fun drain(keepRemainder: Boolean = true): List<Pair<String, Long>> {
        if (pendingMillis.isEmpty()) return emptyList()
        val out = mutableListOf<Pair<String, Long>>()
        val carry = linkedMapOf<String, Long>()
        for ((day, millis) in pendingMillis) {
            val seconds = millis / 1000
            val remainder = millis % 1000
            if (seconds > 0) out += day to seconds
            if (remainder > 0 && keepRemainder) carry[day] = remainder
        }
        pendingMillis.clear()
        pendingMillis.putAll(carry)
        return out
    }
}
