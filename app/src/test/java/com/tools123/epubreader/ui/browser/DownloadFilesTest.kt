package com.tools123.epubreader.ui.browser

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class DownloadFilesTest {
    private fun header(architecture: String): ByteArray {
        val key = "general.architecture".toByteArray()
        return ByteBuffer.allocate(24 + 20 + key.size + architecture.length).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46554747).putInt(3).putLong(1).putLong(1)
            .putLong(key.size.toLong()).put(key).putInt(8).putLong(architecture.length.toLong())
            .put(architecture.toByteArray()).array()
    }

    @Test fun recognizesModelRoleFromContent() {
        assertNull(DownloadFiles.modelKind(header("lfm3")))
        assertEquals("translation", DownloadFiles.modelKind(header("hunyuan-dense")))
    }

    @Test fun excludesUnrecognizedOrIncompleteHeaders() {
        assertNull(DownloadFiles.modelKind(header("clip")))
        assertNull(DownloadFiles.modelKind("GGUF lfm3".toByteArray()))
        assertNull(DownloadFiles.modelKind(header("lfm3").dropLast(1).toByteArray()))
    }
}
