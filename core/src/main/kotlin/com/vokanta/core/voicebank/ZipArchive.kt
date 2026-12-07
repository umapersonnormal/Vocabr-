package com.vokanta.core.voicebank

import com.vokanta.core.util.TextDecoding
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * Minimal ZIP reader that keeps the raw file-name bytes so names can be decoded per entry:
 * UTF-8 flag -> UTF-8; valid UTF-8 with multi-byte sequences -> UTF-8; otherwise Shift_JIS (CP932),
 * which is what Japanese UTAU voicebank archives use. Supports stored/deflated entries and ZIP64 sizes.
 */
class ZipArchive(file: File) : Closeable {
    class Entry(val name: String, val method: Int, val compressedSize: Long, val size: Long, val localHeaderOffset: Long, val crc: Long) {
        val isDirectory get() = name.endsWith("/")
    }

    private val raf = RandomAccessFile(file, "r")
    val entries: List<Entry>

    init {
        entries = readCentralDirectory()
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
    private fun u64(b: ByteArray, o: Int) = u32(b, o) or (u32(b, o + 4) shl 32)

    private fun readCentralDirectory(): List<Entry> {
        val len = raf.length()
        val tailLen = minOf(len, 65557L + 20).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen); raf.readFully(tail)
        var eocd = -1
        for (i in tailLen - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() && tail[i + 2] == 5.toByte() && tail[i + 3] == 6.toByte()) { eocd = i; break }
        }
        if (eocd < 0) throw IOException("Arquivo ZIP inválido ou corrompido (diretório central não encontrado).")
        var count = u16(tail, eocd + 10).toLong()
        var cdSize = u32(tail, eocd + 12)
        var cdOffset = u32(tail, eocd + 16)
        // ZIP64 locator
        val loc = eocd - 20
        if (loc >= 0 && u32(tail, loc) == 0x07064b50L) {
            val z64off = u64(tail, loc + 8)
            val z = ByteArray(56); raf.seek(z64off); raf.readFully(z)
            if (u32(z, 0) == 0x06064b50L) {
                count = u64(z, 32); cdSize = u64(z, 40); cdOffset = u64(z, 48)
            }
        }
        if (cdOffset + cdSize > len) throw IOException("Arquivo ZIP truncado ou corrompido.")
        val cd = ByteArray(cdSize.toInt()); raf.seek(cdOffset); raf.readFully(cd)
        val list = ArrayList<Entry>()
        var p = 0
        for (n in 0 until count) {
            if (p + 46 > cd.size || u32(cd, p) != 0x02014b50L) throw IOException("Entrada do diretório central corrompida.")
            val flags = u16(cd, p + 8)
            val method = u16(cd, p + 10)
            val crc = u32(cd, p + 16)
            var csize = u32(cd, p + 20)
            var usize = u32(cd, p + 24)
            val nlen = u16(cd, p + 28); val xlen = u16(cd, p + 30); val clen = u16(cd, p + 32)
            var lho = u32(cd, p + 42)
            val nameBytes = cd.copyOfRange(p + 46, p + 46 + nlen)
            var x = p + 46 + nlen
            val xend = x + xlen
            while (x + 4 <= xend) {
                val id = u16(cd, x); val sz = u16(cd, x + 2)
                if (id == 1) {
                    var q = x + 4
                    if (usize == 0xFFFFFFFFL) { usize = u64(cd, q); q += 8 }
                    if (csize == 0xFFFFFFFFL) { csize = u64(cd, q); q += 8 }
                    if (lho == 0xFFFFFFFFL) { lho = u64(cd, q); q += 8 }
                }
                x += 4 + sz
            }
            val name = if (flags and 0x800 != 0) String(nameBytes, Charsets.UTF_8) else TextDecoding.decode(nameBytes)
            list.add(Entry(TextDecoding.nfc(name.replace('\\', '/')), method, csize, usize, lho, crc))
            p += 46 + nlen + xlen + clen
        }
        return list
    }

    fun open(entry: Entry): InputStream {
        val h = ByteArray(30)
        raf.seek(entry.localHeaderOffset); raf.readFully(h)
        if (u32(h, 0) != 0x04034b50L) throw IOException("Cabeçalho local corrompido: ${entry.name}")
        val dataStart = entry.localHeaderOffset + 30 + u16(h, 26) + u16(h, 28)
        val raw = RegionStream(raf, dataStart, entry.compressedSize)
        return when (entry.method) {
            0 -> raw
            8 -> InflaterInputStream(raw, Inflater(true), 65536)
            else -> throw IOException("Método de compressão não suportado (${entry.method}) em ${entry.name}")
        }
    }

    override fun close() = raf.close()

    private class RegionStream(val raf: RandomAccessFile, start: Long, val length: Long) : InputStream() {
        private var pos = start
        private val end = start + length
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= end) return -1
            val n = minOf(len.toLong(), end - pos).toInt()
            synchronized(raf) { raf.seek(pos); raf.readFully(b, off, n) }
            pos += n
            return n
        }
        override fun available(): Int = minOf(Int.MAX_VALUE.toLong(), end - pos).toInt()
    }
}
