package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.net.DocumentTasks.Reply
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Status, preview and page downloads share the same gateway bucket. */
internal class PdfReadThrottle(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val lock = Mutex()
    private var next: Long? = null

    suspend fun read(send: suspend () -> Reply): Reply {
        var retries = 0
        while (true) {
            while (true) {
                val wait = lock.withLock {
                    val time = now()
                    val remaining = (next ?: time) - time
                    if (remaining <= 0) next = time + 300
                    remaining
                }
                if (wait <= 0) break
                if (wait > 15_000) return Reply(429, "", null)
                delay(wait)
            }
            val reply = send()
            if (reply.code != 429) return reply
            val seconds = reply.retryAfter?.trim()?.let { header ->
                header.toLongOrNull() ?: runCatching {
                    ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() -
                        System.currentTimeMillis() / 1000
                }.getOrNull()
            }
            val backoff = maxOf(1L shl retries, seconds ?: 0L)
            lock.withLock { next = maxOf(next ?: now(), now() + backoff.coerceAtMost(3600) * 1000) }
            if (retries++ == 3 || backoff > 15) return reply
        }
    }
}
