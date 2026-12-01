package com.tools123.epubreader.data.document

import java.io.File
import java.io.RandomAccessFile

/** Palm database offsets are unsigned, big endian. Validate before launching native code. */
internal object KindleHeader {
    enum class Status { READABLE, ENCRYPTED, INVALID }

    fun inspect(file: File): Status = try {
        RandomAccessFile(file, "r").use { input ->
            if (input.length() < 86) return Status.INVALID
            input.seek(60)
            val type = ByteArray(8).also(input::readFully).toString(Charsets.US_ASCII)
            if (type != "BOOKMOBI") return Status.INVALID
            input.seek(76)
            val count = input.readUnsignedShort()
            if (count == 0 || 78L + count * 8L > input.length()) return Status.INVALID
            val first = input.readInt().toLong() and 0xffffffffL
            if (first < 78L + count * 8L || first + 16 > input.length()) return Status.INVALID
            input.seek(first + 12)
            if (input.readUnsignedShort() != 0) Status.ENCRYPTED else Status.READABLE
        }
    } catch (_: java.io.IOException) {
        Status.INVALID
    }
}
