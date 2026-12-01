package com.tools123.epubreader.data.pdf

import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PdfExportProgressTest {
    @Test fun streamsBytesAndReportsProgress() = runBlocking {
        val target = File.createTempFile("export", ".test")
        try {
            val seen = mutableListOf<Long>()
            val data = ByteArray(65536) { it.toByte() }
            writePdfExport(target, 42, { seen += it.bytes }) { out -> repeat(8) { out.write(data) } }
            assertEquals(524288L, target.length())
            assertEquals(target.length(), seen.last())
            assertTrue(seen.zipWithNext().all { (a, b) -> b > a })
            assertArrayEquals(data, target.readBytes().copyOfRange(0, data.size))
        } finally { target.delete() }
        Unit
    }

    @Test fun cancellationStopsFurtherWrites() = runBlocking {
        val target = File.createTempFile("export", ".test")
        try {
            val job = launch {
                writePdfExport(target, 42, { if (it.bytes > 0) cancel() }) { out ->
                    repeat(16) { out.write(ByteArray(65536)) }
                }
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(65536L, target.length())
        } finally { target.delete() }
        Unit
    }
}
