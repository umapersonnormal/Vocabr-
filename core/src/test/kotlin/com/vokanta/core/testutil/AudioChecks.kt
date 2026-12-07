package com.vokanta.core.testutil

import com.vokanta.core.audio.Yin
import com.vokanta.core.music.MusicMath

object AudioChecks {
    fun rms(a: FloatArray, from: Int = 0, to: Int = a.size): Double {
        var s = 0.0; val f = from.coerceIn(0, a.size); val t = to.coerceIn(f, a.size)
        for (i in f until t) s += a[i] * a[i].toDouble()
        return if (t > f) Math.sqrt(s / (t - f)) else 0.0
    }
    fun peak(a: FloatArray) = a.maxOfOrNull { Math.abs(it) } ?: 0f
    fun allFinite(a: FloatArray) = a.all { !it.isNaN() && !it.isInfinite() }

    /** Median detected tone (MIDI number, fractional) between two sample indices. */
    fun medianTone(a: FloatArray, from: Int, to: Int): Double {
        val seg = a.copyOfRange(from.coerceIn(0, a.size), to.coerceIn(0, a.size))
        val tr = Yin.analyze(seg)
        val v = tr.f0.filter { it > 0 }.sorted()
        if (v.isEmpty()) return Double.NaN
        return MusicMath.freqToTone(v[v.size / 2])
    }
}
