package com.tools123.epubreader.data.document

import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.charset.UnsupportedCharsetException

object SourceTextCodec {

    private val BOMS = listOf(
        byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) to Charset.forName("UTF-32LE"),
        byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte()) to Charset.forName("UTF-32BE"),
        byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) to StandardCharsets.UTF_8,
        byteArrayOf(0xFF.toByte(), 0xFE.toByte()) to StandardCharsets.UTF_16LE,
        byteArrayOf(0xFE.toByte(), 0xFF.toByte()) to StandardCharsets.UTF_16BE,
    )

    private val aozoraSignature = Regex("""青空文庫|［＃(?:改ページ|改丁|改見開き)］|｜[^｜《》\s]{1,60}《[\p{sc=Hiragana}\p{sc=Katakana}ー・]{1,60}》""")
    private val DECLARED = Regex("""charset\s*=\s*["']?\s*([A-Za-z0-9_\-]+)""", RegexOption.IGNORE_CASE)

    fun decode(bytes: ByteArray, allowDeclaration: Boolean = true): String {
        for ((prefix, charset) in BOMS) {
            if (startsWith(bytes, prefix)) {
                return normalize(String(bytes, prefix.size, bytes.size - prefix.size, charset))
            }
        }
        guessUtf16(bytes)?.let { return normalize(it) }
        val head = String(bytes, 0, minOf(bytes.size, 1024), StandardCharsets.ISO_8859_1)
        if (allowDeclaration) declaredCharset(head)?.let { return normalize(String(bytes, it)) }
        decodeStrict(bytes, StandardCharsets.UTF_8)?.let { return normalize(it) }
        // GB18030 and Windows-31J overlap. Prefer Japanese only with an Aozora signature.
        val probe = String(bytes, 0, minOf(bytes.size, 32_768), Charset.forName("Shift_JIS"))
        if (aozoraSignature.containsMatchIn(probe)) {
            fallback(bytes, "windows-31j")?.let { return normalize(it) }
            fallback(bytes, "Shift_JIS")?.let { return normalize(it) }
        }
        fallback(bytes, "GB18030")?.let { return normalize(it) }
        return normalize(String(bytes, StandardCharsets.ISO_8859_1))
    }

    // Require consistent zero-byte parity: arbitrary Chinese bytes are ambiguous without a BOM.
    private fun guessUtf16(bytes: ByteArray): String? {
        if (bytes.size < 4 || bytes.size % 2 != 0) return null
        val pairs = minOf(bytes.size / 2, 8192)
        var even = 0
        var odd = 0
        for (i in 0 until pairs) {
            if (bytes[i * 2] == 0.toByte()) even++
            if (bytes[i * 2 + 1] == 0.toByte()) odd++
        }
        val charset = when {
            odd >= 2 && odd > pairs / 5 && even * 4 < odd -> StandardCharsets.UTF_16LE
            even >= 2 && even > pairs / 5 && odd * 4 < even -> StandardCharsets.UTF_16BE
            else -> return null
        }
        return decodeStrict(bytes, charset)?.takeIf { '\u0000' !in it }
    }

    fun declaredCharset(head: String): Charset? {
        val name = DECLARED.find(head)?.groupValues?.get(1) ?: return null
        return runCatching { Charset.forName(name) }.getOrNull()
    }

    private fun fallback(bytes: ByteArray, name: String): String? = try {
        decodeStrict(bytes, Charset.forName(name))
    } catch (e: UnsupportedCharsetException) {
        null
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        null
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun normalize(text: String): String = text
        .removePrefix("\uFEFF")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
}
