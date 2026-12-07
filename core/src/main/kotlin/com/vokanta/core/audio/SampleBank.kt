package com.vokanta.core.audio

import java.io.File

/** Analysis of one source WAV: samples (mono, 44.1 kHz), f0 track and pitch marks. Built once, cached. */
class SourceAnalysis(val path: String, val samples: FloatArray, val f0: F0Track, val f0FromFrq: Boolean) {
    val wavMax: Float = samples.maxOfOrNull { Math.abs(it) } ?: 0f
    val average: Double = f0.average
    /** Pitch marks (sample index) and whether each one is voiced and its local period. */
    val marks: IntArray
    val markVoiced: BooleanArray
    val markPeriod: FloatArray

    init {
        val fs = WavIO.SAMPLE_RATE
        val lp = lowpass(samples, 1000.0)
        val m = ArrayList<Int>(); val v = ArrayList<Boolean>(); val p = ArrayList<Float>()
        val unvoicedPeriod = fs / 160.0
        var n = 0.0
        val len = samples.size
        var prevVoiced = false
        while (n < len) {
            val i = n.toInt()
            val f = f0.at(i.toDouble())
            if (f > 0) {
                val period = fs / f
                var mark = i
                val lo: Int; val hi: Int
                if (!prevVoiced) { lo = i; hi = minOf(len - 1, (i + period).toInt()) }
                else { lo = maxOf(0, (i - period * 0.25).toInt()); hi = minOf(len - 1, (i + period * 0.25).toInt()) }
                var best = Float.NEGATIVE_INFINITY
                for (k in lo..hi) if (lp[k] > best) { best = lp[k]; mark = k }
                if (m.isNotEmpty() && mark <= m.last() + period * 0.5) mark = (m.last() + period).toInt().coerceAtMost(len - 1)
                if (m.isNotEmpty() && mark <= m.last()) break
                m.add(mark); v.add(true); p.add(period.toFloat())
                n = mark + period
                prevVoiced = true
            } else {
                m.add(i); v.add(false); p.add(unvoicedPeriod.toFloat())
                n = i + unvoicedPeriod
                prevVoiced = false
            }
        }
        marks = m.toIntArray(); markVoiced = v.toBooleanArray(); markPeriod = p.toFloatArray()
    }

    fun nearestMark(sample: Double): Int {
        var idx = marks.binarySearch(sample.toInt())
        if (idx < 0) idx = -idx - 1
        if (idx <= 0) return 0
        if (idx >= marks.size) return marks.size - 1
        return if (sample - marks[idx - 1] < marks[idx] - sample) idx - 1 else idx
    }

    val memoryBytes: Long get() = samples.size * 4L + marks.size * 9L + f0.f0.size * 8L

    companion object {
        fun lowpass(x: FloatArray, fc: Double): FloatArray {
            val fs = WavIO.SAMPLE_RATE.toDouble()
            val w0 = 2 * Math.PI * fc / fs
            val alpha = Math.sin(w0) / (2 * 0.7071)
            val cs = Math.cos(w0)
            val b0 = (1 - cs) / 2; val b1 = 1 - cs; val b2 = (1 - cs) / 2
            val a0 = 1 + alpha; val a1 = -2 * cs; val a2 = 1 - alpha
            fun pass(input: FloatArray, reverse: Boolean): FloatArray {
                val out = FloatArray(input.size)
                var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
                for (j in input.indices) {
                    val i = if (reverse) input.size - 1 - j else j
                    val x0 = input[i].toDouble()
                    val y0 = (b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
                    out[i] = y0.toFloat(); x2 = x1; x1 = x0; y2 = y1; y1 = y0
                }
                return out
            }
            return pass(pass(x, false), true)
        }
    }
}

/**
 * Loads and caches source analyses on demand with an LRU memory budget.
 * F0 comes from the UTAU .frq file next to the wav when present (as UTAU/OpenUtau), otherwise from YIN;
 * YIN results can be persisted in [analysisCacheDir] (never next to the user's files).
 */
class SampleBank(private val memoryBudgetBytes: Long = 96L * 1024 * 1024, private val analysisCacheDir: File? = null) {
    private val map = object : LinkedHashMap<String, SourceAnalysis>(64, 0.75f, true) {}
    private var used = 0L

    @Synchronized fun clear() { map.clear(); used = 0 }

    fun get(path: String): SourceAnalysis {
        synchronized(this) { map[path]?.let { return it } }
        val a = load(path)
        synchronized(this) {
            map[path]?.let { return it }
            map[path] = a; used += a.memoryBytes
            val it = map.entries.iterator()
            while (used > memoryBudgetBytes && map.size > 1 && it.hasNext()) {
                val e = it.next()
                if (e.key == path) continue
                used -= e.value.memoryBytes; it.remove()
            }
        }
        return a
    }

    private fun load(path: String): SourceAnalysis {
        val file = File(path)
        if (!file.isFile) throw java.io.IOException("Sample não encontrado: $path")
        val samples = WavIO.readMono44k(file)
        var track = FrqReader.read(FrqReader.frqFileFor(file))
        var fromFrq = track != null
        if (track != null && track.f0.size * track.hop < samples.size * 0.8) { track = null; fromFrq = false }
        if (track == null) track = cachedYin(file, samples)
        return SourceAnalysis(path, samples, track, fromFrq)
    }

    private fun cachedYin(file: File, samples: FloatArray): F0Track {
        val dir = analysisCacheDir
        val key = (file.path + ":" + file.length() + ":" + file.lastModified()).hashCode().toUInt().toString(16)
        val cache = dir?.let { File(it, "f0-$key.bin") }
        if (cache != null && cache.isFile) {
            try {
                java.io.DataInputStream(cache.inputStream().buffered()).use { inp ->
                    val hop = inp.readInt(); val n = inp.readInt()
                    return F0Track(DoubleArray(n) { inp.readFloat().toDouble() }, hop)
                }
            } catch (e: Exception) { /* recompute */ }
        }
        val t = Yin.analyze(samples)
        if (cache != null) {
            try {
                cache.parentFile?.mkdirs()
                java.io.DataOutputStream(cache.outputStream().buffered()).use { o ->
                    o.writeInt(t.hop); o.writeInt(t.f0.size); t.f0.forEach { o.writeFloat(it.toFloat()) }
                }
            } catch (e: Exception) { }
        }
        return t
    }
}
