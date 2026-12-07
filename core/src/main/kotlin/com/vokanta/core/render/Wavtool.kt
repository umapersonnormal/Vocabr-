package com.vokanta.core.render

import com.vokanta.core.music.MusicMath

/** Envelope point: x in samples from the segment start, y gain (0..1+). */
class EnvPoint(val x: Double, val y: Double)

class WavtoolSegment(
    /** Resampler output (starts at the oto offset). */
    val samples: FloatArray,
    /** Position of the segment start in the phrase buffer (samples). */
    val posSamples: Int,
    /** Samples to skip at the start of [samples] (OpenUtau skipOver). */
    val skipSamples: Int,
    val envelope: List<EnvPoint>,
)

/**
 * Concatenates resampled notes with crossfade envelopes. Port of OpenUtau.Classic.SharpWavtool
 * (MIT, Copyright (c) 2014 StAkira): envelopes built from preutterance/overlap fade each segment in and out,
 * overlapping regions are summed (crossfade), and the "convergence" mode aligns the phase of the
 * fundamental at each junction to avoid comb filtering and clicks.
 */
class Wavtool(val phaseComp: Boolean = true) {
    val id get() = if (phaseComp) "convergence" else "simple"

    fun concatenate(segments: List<WavtoolSegment>, f0AtSample: (Int) -> Double): FloatArray {
        val correction = IntArray(segments.size)
        if (phaseComp && segments.size > 1) {
            val headPhase = arrayOfNulls<Double>(segments.size)
            val tailPhase = arrayOfNulls<Double>(segments.size)
            val headF0 = DoubleArray(segments.size)
            for ((i, s) in segments.withIndex()) {
                val env = s.envelope
                val hc = ((env[0].x + env[1].x) * 0.5).toInt()
                val hs = maxOf(hc - 440, 0)
                val hw = slice(s.samples, hs, minOf(880, s.samples.size - hs))
                headF0[i] = f0AtSample(s.posSamples - s.skipSamples + hs + hw.size / 2)
                headPhase[i] = calcPhase(hw, s.posSamples - s.skipSamples + hs, 44100, headF0[i])
                val tc = ((env[env.size - 1].x + env[env.size - 2].x) * 0.5).toInt()
                val ts = maxOf(tc - 440, 0)
                val tw = slice(s.samples, ts, minOf(880, s.samples.size - ts))
                val tf0 = f0AtSample(s.posSamples - s.skipSamples + ts + tw.size / 2)
                tailPhase[i] = calcPhase(tw, s.posSamples - s.skipSamples + ts, 44100, tf0)
            }
            for (i in 1 until segments.size) {
                val tp = tailPhase[i - 1] ?: continue
                val hp = headPhase[i] ?: continue
                val lastCorrAngle = correction[i - 1] * 2.0 * Math.PI / 44100.0 * headF0[i]
                var diff = hp - (tp - lastCorrAngle)
                while (diff < 0) diff += 2 * Math.PI
                while (diff >= 2 * Math.PI) diff -= 2 * Math.PI
                if (Math.abs(diff - 2 * Math.PI) < diff) diff -= 2 * Math.PI
                correction[i] = (diff / 2 / Math.PI * 44100 / headF0[i]).toInt()
            }
        }
        var length = 0
        for ((i, s) in segments.withIndex()) length = maxOf(length, s.posSamples + correction[i] + s.samples.size - s.skipSamples)
        val out = FloatArray(maxOf(length, 0))
        for ((si, s) in segments.withIndex()) {
            val samples = s.samples.copyOf()
            applyEnvelope(samples, s.envelope)
            val base = s.posSamples + correction[si]
            for (i in maxOf(0, -s.skipSamples) until samples.size - s.skipSamples) {
                val o = base + i
                if (o < 0 || o >= out.size) continue
                out[o] += samples[s.skipSamples + i]
            }
        }
        return out
    }

    private fun slice(a: FloatArray, start: Int, len: Int): FloatArray =
        if (len <= 0 || start >= a.size) FloatArray(0) else a.copyOfRange(start, minOf(a.size, start + len))

    companion object {
        fun applyEnvelope(samples: FloatArray, env: List<EnvPoint>) {
            var next = 0
            for (i in samples.indices) {
                while (next < env.size && i > env[next].x) next++
                val gain = when {
                    next == 0 -> env.first().y
                    next >= env.size -> env.last().y
                    else -> {
                        val p0 = env[next - 1]; val p1 = env[next]
                        if (p0.x >= p1.x) p0.y else p0.y + (p1.y - p0.y) * (i - p0.x) / (p1.x - p0.x)
                    }
                }
                samples[i] = (samples[i] * gain).toFloat()
            }
        }

        /** Phase of the fundamental at the window centre, after a resonant peak filter (MATLAB iirpeak design). */
        fun calcPhase(samples0: FloatArray, offset: Int, fs: Int, f: Double): Double? {
            if (samples0.size < 4 || f <= 0 || f.isNaN()) return null
            val w0 = 2 * Math.PI * f / fs
            val bw = w0 / 5.0
            val gb = 1 / Math.sqrt(2.0)
            val beta = Math.sqrt(1 - gb * gb) / gb * Math.tan(bw / 2)
            val g = 1 / (1 + beta)
            val b0 = 1 - g; val b2 = -(1 - g)
            val a1 = -2 * g * Math.cos(w0); val a2 = 2 * g - 1
            fun filt(x: DoubleArray): DoubleArray {
                val y = DoubleArray(x.size)
                var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
                for (i in x.indices) {
                    val v = b0 * x[i] + b2 * x2 - a1 * y1 - a2 * y2
                    y[i] = v; x2 = x1; x1 = x[i]; y2 = y1; y1 = v
                }
                return y
            }
            var s = filt(DoubleArray(samples0.size) { samples0[it].toDouble() })
            s = filt(s.reversedArray()).reversedArray()
            if (s.maxOrNull()!! > 10) return null
            var left = 0.0; var right = 0.0
            for (i in s.size / 2 - 1 downTo 1) if (s[i] >= s[i - 1] && s[i] >= s[i + 1]) { left = i.toDouble(); break }
            for (i in s.size / 2..s.size - 2) if (s[i] >= s[i - 1] && s[i] >= s[i + 1]) { right = i.toDouble(); break }
            if (left >= right) return null
            val actualF = fs / (right - left)
            if (Math.abs(f - actualF) > f * 0.25) return null
            val t = (offset + (left + right) * 0.5) / fs * f
            return 2 * Math.PI * (Math.rint(t) - t)
        }

        fun toneCentsToFreq(cents: Double) = MusicMath.toneToFreq(cents / 100.0)
    }
}
