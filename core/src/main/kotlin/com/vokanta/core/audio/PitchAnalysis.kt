package com.vokanta.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Fundamental-frequency track: f0[i] in Hz at time i*hop samples (0 = unvoiced). */
class F0Track(val f0: DoubleArray, val hop: Int, val sampleRate: Int = 44100) {
    fun at(sample: Double): Double {
        if (f0.isEmpty()) return 0.0
        val x = sample / hop
        val i = Math.floor(x).toInt().coerceIn(0, f0.size - 1)
        val j = (i + 1).coerceAtMost(f0.size - 1)
        val a = f0[i]; val b = f0[j]
        if (a <= 0 || b <= 0) return if (x - i < 0.5) a else b
        val t = (x - i).coerceIn(0.0, 1.0)
        return a + (b - a) * t
    }

    val average: Double get() {
        val v = f0.filter { it > 0 }
        return if (v.isEmpty()) 0.0 else v.sorted()[v.size / 2]
    }
}

/**
 * UTAU .frq reader ("FREQ0003": hop size, average f0, 16 reserved bytes, count, then (f0, amplitude) doubles).
 * Same layout parsed by OpenUtau.Classic.Frq.
 */
object FrqReader {
    fun frqFileFor(wav: File): File = File(wav.parentFile, wav.name.substringBeforeLast('.') + "_wav.frq")

    fun read(file: File): F0Track? {
        if (!file.isFile) return null
        return try {
            val b = file.readBytes()
            if (b.size < 40 || String(b, 0, 8, Charsets.ISO_8859_1) != "FREQ0003") return null
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val hop = bb.getInt(8)
            val n = bb.getInt(36)
            if (hop <= 0 || n <= 0 || 40 + n * 16 > b.size) return null
            val f0 = DoubleArray(n) { i -> bb.getDouble(40 + i * 16).let { if (it.isNaN() || it < 60.0 || it > 2000.0) 0.0 else it } }
            F0Track(f0, hop)
        } catch (e: Exception) { null }
    }
}

/** YIN-based f0 estimator (de Cheveigné & Kawahara 2002), used when no .frq is available or it is unusable. */
object Yin {
    fun analyze(x: FloatArray, sampleRate: Int = 44100, hop: Int = 256, fMin: Double = 70.0, fMax: Double = 1000.0, threshold: Double = 0.15): F0Track {
        val maxLag = (sampleRate / fMin).toInt()
        val minLag = (sampleRate / fMax).toInt().coerceAtLeast(2)
        val win = maxLag
        val frames = if (x.isEmpty()) 0 else x.size / hop + 1
        val f0 = DoubleArray(frames)
        val d = DoubleArray(maxLag + 1)
        // global energy reference for voicing decision
        var peak = 0f
        for (v in x) if (Math.abs(v) > peak) peak = Math.abs(v)
        val energyFloor = (peak * 0.02).let { it * it }.toDouble()
        for (fi in 0 until frames) {
            val start = fi * hop - win / 2
            if (start < 0 || start + win + maxLag >= x.size) { f0[fi] = 0.0; continue }
            var energy = 0.0
            for (j in 0 until win) { val v = x[start + j]; energy += v * v }
            if (energy / win < energyFloor) { f0[fi] = 0.0; continue }
            d[0] = 0.0
            var running = 0.0
            var best = -1
            for (tau in 1..maxLag) {
                var s = 0.0
                var j = 0
                while (j < win) { val diff = x[start + j] - x[start + j + tau]; s += diff * diff; j += 1 }
                running += s
                d[tau] = if (running > 0) s * tau / running else 1.0
                if (tau >= minLag && best < 0 && d[tau] < threshold) {
                    // descend to local minimum
                    var t = tau
                    while (t + 1 <= maxLag) {
                        var s2 = 0.0
                        for (k in 0 until win) { val diff = x[start + k] - x[start + k + t + 1]; s2 += diff * diff }
                        val r2 = running + s2
                        val d2 = if (r2 > 0) s2 * (t + 1) / r2 else 1.0
                        if (d2 < d[t]) { d[t + 1] = d2; running = r2; t++ } else break
                    }
                    best = t
                    break
                }
            }
            if (best < 0) { f0[fi] = 0.0; continue }
            // parabolic interpolation
            val t = best
            val y0 = if (t > 1) d[t - 1] else d[t]; val y1 = d[t]; val y2 = if (t + 1 <= maxLag && d[t + 1] != 0.0) d[t + 1] else d[t]
            val denom = y0 - 2 * y1 + y2
            val shift = if (Math.abs(denom) > 1e-12) 0.5 * (y0 - y2) / denom else 0.0
            val period = t + shift.coerceIn(-1.0, 1.0)
            f0[fi] = sampleRate / period
        }
        // median smoothing of isolated errors
        val out = f0.copyOf()
        for (i in 1 until frames - 1) {
            val a = f0[i - 1]; val b = f0[i]; val c = f0[i + 1]
            if (a > 0 && c > 0 && b > 0) {
                val m = listOf(a, b, c).sorted()[1]
                if (Math.abs(b - m) / m > 0.2) out[i] = m
            } else if (a > 0 && c > 0 && b == 0.0) out[i] = (a + c) / 2
            else if (a == 0.0 && c == 0.0) out[i] = 0.0
        }
        return F0Track(out, hop, sampleRate)
    }
}
