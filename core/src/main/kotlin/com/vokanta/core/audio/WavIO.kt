package com.vokanta.core.audio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class WavData(val samples: FloatArray, val sampleRate: Int, val channels: Int, val bitsPerSample: Int)

/** WAV reader/writer. Reads PCM 8/16/24/32-bit and IEEE float, mono or multichannel (first channel, as OpenUtau ToMono(1,0)). */
object WavIO {
    const val SAMPLE_RATE = 44100

    fun read(file: File): WavData = read(file.readBytes(), file.name)

    fun read(bytes: ByteArray, name: String = "wav"): WavData {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(bytes, 8, 4, Charsets.ISO_8859_1) != "WAVE")
            throw IOException("$name: não é um arquivo WAV válido")
        var pos = 12
        var fmt = -1; var channels = 1; var rate = 44100; var bits = 16
        var dataPos = -1; var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val len = bb.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    fmt = bb.getShort(body).toInt() and 0xffff
                    channels = bb.getShort(body + 2).toInt()
                    rate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt()
                    if (fmt == 0xFFFE && len >= 26) fmt = bb.getShort(body + 24).toInt() and 0xffff
                }
                "data" -> { dataPos = body; dataLen = minOf(len, (bytes.size - body).toLong()).toInt() }
            }
            pos = body + len.toInt() + (len.toInt() and 1)
            if (dataPos >= 0 && fmt >= 0) break
        }
        if (fmt < 0 || dataPos < 0) throw IOException("$name: WAV sem bloco fmt/data")
        if (channels <= 0) throw IOException("$name: número de canais inválido")
        val bytesPer = bits / 8
        if (bytesPer <= 0) throw IOException("$name: bits por amostra inválido ($bits)")
        val frame = bytesPer * channels
        val n = dataLen / frame
        val out = FloatArray(n)
        for (i in 0 until n) {
            val o = dataPos + i * frame
            out[i] = when {
                fmt == 3 && bits == 32 -> bb.getFloat(o)
                fmt == 3 && bits == 64 -> bb.getDouble(o).toFloat()
                bits == 8 -> ((bytes[o].toInt() and 0xff) - 128) / 128f
                bits == 16 -> bb.getShort(o) / 32768f
                bits == 24 -> ((bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8) or (bytes[o + 2].toInt() shl 16)) / 8388608f
                bits == 32 -> bb.getInt(o) / 2147483648f
                else -> throw IOException("$name: formato WAV não suportado (fmt=$fmt bits=$bits)")
            }
        }
        for (i in out.indices) if (out[i].isNaN() || out[i].isInfinite()) out[i] = 0f
        return WavData(out, rate, channels, bits)
    }

    /** Reads a WAV and returns mono float samples at 44100 Hz. */
    fun readMono44k(file: File): FloatArray {
        val w = read(file)
        return if (w.sampleRate == SAMPLE_RATE) w.samples else Resample.convert(w.samples, w.sampleRate, SAMPLE_RATE)
    }

    fun write(file: File, samples: FloatArray, sampleRate: Int = 44100, bits: Int = 16) {
        file.parentFile?.mkdirs()
        file.outputStream().buffered(1 shl 16).use { write(it, samples, sampleRate, bits) }
    }

    fun write(out: OutputStream, samples: FloatArray, sampleRate: Int, bits: Int) = write(out, samples.size, sampleRate, bits) { samples[it] }

    /** Streams [length] samples given by [sample] (no intermediate copy of the whole song). */
    fun write(out: OutputStream, length: Int, sampleRate: Int, bits: Int, sample: (Int) -> Float) {
        require(bits == 16 || bits == 24 || bits == 32) { "bits deve ser 16, 24 ou 32" }
        val bytesPer = bits / 8
        val dataLen = length.toLong() * bytesPer
        require(dataLen + 36 <= 0xFFFFFFFFL) { "WAV > 4 GB" }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray(Charsets.ISO_8859_1)); h.putInt((36 + dataLen).toInt()); h.put("WAVE".toByteArray(Charsets.ISO_8859_1))
        h.put("fmt ".toByteArray(Charsets.ISO_8859_1)); h.putInt(16); h.putShort(1); h.putShort(1)
        h.putInt(sampleRate); h.putInt(sampleRate * bytesPer); h.putShort(bytesPer.toShort()); h.putShort(bits.toShort())
        h.put("data".toByteArray(Charsets.ISO_8859_1)); h.putInt(dataLen.toInt())
        out.write(h.array())
        val buf = ByteBuffer.allocate(8192 * bytesPer).order(ByteOrder.LITTLE_ENDIAN)
        var seed = 22222L
        for (idx in 0 until length) {
            val s0 = sample(idx)
            val s = if (s0.isNaN() || s0.isInfinite()) 0f else s0
            when (bits) {
                16 -> {
                    // TPDF dither
                    seed = seed * 6364136223846793005L + 1442695040888963407L
                    val r1 = ((seed ushr 33) and 0xffff).toFloat() / 65536f
                    seed = seed * 6364136223846793005L + 1442695040888963407L
                    val r2 = ((seed ushr 33) and 0xffff).toFloat() / 65536f
                    val v = Math.round(s * 32767f + (r1 - r2)).coerceIn(-32768, 32767)
                    buf.putShort(v.toShort())
                }
                24 -> {
                    val v = Math.round(s.coerceIn(-1f, 1f) * 8388607f)
                    buf.put((v and 0xff).toByte()); buf.put(((v shr 8) and 0xff).toByte()); buf.put(((v shr 16) and 0xff).toByte())
                }
                32 -> buf.putInt(Math.round(s.coerceIn(-1f, 1f).toDouble() * 2147483647.0).toInt())
            }
            if (!buf.hasRemaining()) { out.write(buf.array(), 0, buf.position()); buf.clear() }
        }
        out.write(buf.array(), 0, buf.position())
    }

    /**
     * Writes a rendered mix as a WAV that starts at 0 ms of the timeline ([startMs] = timeline position of
     * sample 0, at 44.1 kHz), converting to [sampleRate] on the fly.
     */
    fun writeTimeline(out: OutputStream, samples: FloatArray, startMs: Double, sampleRate: Int, bits: Int) {
        val lead = Math.round(startMs * 44.1).toInt()
        val len44 = maxOf(0, samples.size + lead)
        val at44: (Int) -> Float = { i -> val k = i - lead; if (k in samples.indices) samples[k] else 0f }
        if (sampleRate == SAMPLE_RATE) write(out, len44, sampleRate, bits, at44)
        else {
            val r = Resample.Converter(len44, SAMPLE_RATE, sampleRate, at44)
            write(out, r.outLength, sampleRate, bits) { r.at(it) }
        }
    }

    fun toBytes(samples: FloatArray, sampleRate: Int, bits: Int): ByteArray =
        ByteArrayOutputStream().also { write(it, samples, sampleRate, bits) }.toByteArray()
}

/** Band-limited sample-rate conversion (windowed-sinc, Kaiser-like Blackman window). */
object Resample {
    fun convert(input: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || input.isEmpty()) return input.copyOf()
        val c = Converter(input.size, from, to) { input[it] }
        return FloatArray(c.outLength) { c.at(it) }
    }

    /** Computes output sample [at] on demand from an input given by index (inputs outside 0 until [inLength] are ignored). */
    class Converter(private val inLength: Int, from: Int, to: Int, private val input: (Int) -> Float) {
        private val ratio = to.toDouble() / from
        val outLength = Math.floor(inLength * ratio).toInt()
        private val cutoff = minOf(1.0, ratio) * 0.95
        private val half = 16
        private val step = 1.0 / ratio

        fun at(i: Int): Float {
            val center = i * step
            val c = Math.floor(center).toInt()
            var acc = 0.0; var wsum = 0.0
            for (k in c - half + 1..c + half) {
                if (k < 0 || k >= inLength) continue
                val x = (center - k)
                val sinc = if (Math.abs(x) < 1e-9) cutoff else sin(PI * x * cutoff) / (PI * x)
                val wpos = (x / half + 1) / 2
                val w = if (wpos < 0 || wpos > 1) 0.0 else 0.42 - 0.5 * Math.cos(2 * PI * wpos) + 0.08 * Math.cos(4 * PI * wpos)
                acc += input(k) * sinc * w; wsum += sinc * w
            }
            return (if (wsum != 0.0) acc / wsum else acc).toFloat()
        }
    }
}
