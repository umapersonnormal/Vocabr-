package com.vokanta.core.util

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/**
 * Text decoding helpers for UTAU files. Classic UTAU files are Shift_JIS (CP932);
 * newer banks frequently use UTF-8. OpenUtau defaults to Shift_JIS unless character.yaml
 * declares text_file_encoding or oto.ini starts with "#Charset:".
 */
object TextDecoding {
    val SHIFT_JIS: Charset = try { Charset.forName("windows-31j") } catch (e: Exception) { Charset.forName("Shift_JIS") }
    val UTF8: Charset = Charsets.UTF_8

    fun charsetFor(name: String?): Charset? {
        if (name.isNullOrBlank()) return null
        val n = name.trim().lowercase()
        return try {
            when (n) {
                "shift_jis", "shift-jis", "sjis", "cp932", "ms932", "windows-31j" -> SHIFT_JIS
                "utf8", "utf-8" -> UTF8
                else -> Charset.forName(name.trim())
            }
        } catch (e: Exception) { null }
    }

    fun isStrictUtf8(bytes: ByteArray): Boolean = try {
        UTF8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)); true
    } catch (e: CharacterCodingException) { false }

    fun hasNonAscii(bytes: ByteArray): Boolean = bytes.any { it < 0 }

    fun hasUtf8Bom(bytes: ByteArray) = bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()

    /**
     * Decodes text. If [declared] is given it is used. Otherwise: UTF-8 BOM -> UTF-8;
     * bytes that are valid UTF-8 containing multi-byte sequences -> UTF-8; else [fallback] (Shift_JIS).
     */
    fun decode(bytes: ByteArray, declared: Charset? = null, fallback: Charset = SHIFT_JIS): String {
        if (hasUtf8Bom(bytes)) return String(bytes, 3, bytes.size - 3, UTF8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        if (declared != null) return String(bytes, declared)
        if (hasNonAscii(bytes) && isStrictUtf8(bytes)) return String(bytes, UTF8)
        return String(bytes, fallback)
    }

    fun detect(bytes: ByteArray, fallback: Charset = SHIFT_JIS): Charset =
        if (hasUtf8Bom(bytes) || (hasNonAscii(bytes) && isStrictUtf8(bytes))) UTF8 else fallback

    fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)
    fun isNormalizedNfc(s: String): Boolean = Normalizer.isNormalized(s, Normalizer.Form.NFC)

    fun lines(text: String): List<String> = text.split("\r\n", "\n", "\r")
}
