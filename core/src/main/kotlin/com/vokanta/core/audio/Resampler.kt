package com.vokanta.core.audio

import com.vokanta.core.music.MusicMath

/**
 * Parameters of one resampler call, equivalent to a UTAU resampler command line / OpenUtau ResamplerItem:
 * the output starts at the oto offset, the consonant (fixed) part is scaled by the velocity, the rest is
 * stretched to reach [durRequired] (never compressed, as OpenUtau's built-in resampler), and the pitch
 * follows [pitchCents] (relative to [tone], one value every [pitchIntervalMs] from the output start).
 */
class ResamplerRequest(
    val source: SourceAnalysis,
    val offset: Double,
    val consonant: Double,
    val cutoff: Double,
    val durRequired: Double,
    val velocity: Double,
    val tone: Int,
    val pitchCents: IntArray,
    val pitchIntervalMs: Double,
    val modulation: Double = 0.0,
    val volume: Double = 100.0,
    val gender: Double = 0.0,
    val breathiness: Double = 0.0,
    val peakCompensation: Int = 86,
)

class CancellationToken {
    @Volatile var cancelled = false
    fun cancel() { cancelled = true }
    fun check() { if (cancelled) throw java.util.concurrent.CancellationException("Renderização cancelada") }
}

interface Resampler {
    val id: String
    val name: String
    fun resample(req: ResamplerRequest, cancel: CancellationToken? = null): FloatArray
}

/**
 * Built-in pitch-synchronous overlap-add (TD-PSOLA) resampler.
 * Changes pitch by re-spacing two-period Hann-windowed grains taken at pitch marks of the source,
 * which keeps the formants (vocal timbre) instead of speeding the sample up. Time is mapped with the
 * same consonant/vowel rules as OpenUtau's Worldline resampler. Supports modulation (keeping part of the
 * source's own pitch movement), velocity, volume, gender (formant shift, like the UTAU 'g' flag),
 * breathiness and OpenUtau-style automatic peak normalisation ('P' flag, default 86).
 */
class PsolaResampler : Resampler {
    override val id = "psola"
    override val name = "PSOLA (integrado)"

    override fun resample(req: ResamplerRequest, cancel: CancellationToken?): FloatArray {
        val fs = WavIO.SAMPLE_RATE.toDouble()
        val src = req.source
        val x = src.samples
        val wavMs = x.size / fs * 1000.0
        val srcStartMs = req.offset.coerceIn(0.0, wavMs)
        var srcEndMs = if (req.cutoff < 0) req.offset - req.cutoff else wavMs - req.cutoff
        srcEndMs = srcEndMs.coerceIn(srcStartMs, wavMs)
        if (srcEndMs - srcStartMs < 1.0) srcEndMs = minOf(wavMs, srcStartMs + 10.0)
        val outLen = Math.ceil(req.durRequired * fs / 1000.0).toInt().coerceAtLeast(1)
        val out = DoubleArray(outLen + 4096)
        val wsum = DoubleArray(outLen + 4096)

        // Time map (ms in output -> ms in source), port of Worldline.cs stretch rules.
        val srcLengthMs = srcEndMs - srcStartMs
        val consonantSpeed = Math.pow(0.5, 1.0 - req.velocity / 100.0)
        val srcConsonantMs = minOf(req.consonant, srcLengthMs)
        val srcVowelMs = srcLengthMs - srcConsonantMs
        val dstConsonantMs = srcConsonantMs / consonantSpeed
        val dstVowelMs = req.durRequired - dstConsonantMs
        val vowelSpeed = if (dstVowelMs > 0) (srcVowelMs / dstVowelMs).coerceIn(0.01, 1.0) else 1.0
        fun mapMs(dstMs: Double): Double {
            val s = if (dstMs < dstConsonantMs) dstMs * consonantSpeed else srcConsonantMs + (dstMs - dstConsonantMs) * vowelSpeed
            return srcStartMs + minOf(s, srcLengthMs)
        }

        // Region statistics for auto gain (OpenUtau GetAutoGain).
        val s0 = (srcStartMs * fs / 1000).toInt().coerceIn(0, x.size)
        val s1 = (srcEndMs * fs / 1000).toInt().coerceIn(s0, x.size)
        var segMax = 0f
        for (i in s0 until s1) if (Math.abs(x[i]) > segMax) segMax = Math.abs(x[i])
        var voicedFrames = 0; var frames = 0
        run {
            var i = s0
            while (i < s1) { frames++; if (src.f0.at(i.toDouble()) > 0) voicedFrames++; i += src.f0.hop }
        }
        val voicedRatio = if (frames > 0) voicedFrames.toDouble() / frames else 0.0
        val weight = 1.0 / (1.0 + Math.exp(5.0 - 10.0 * voicedRatio))
        val maxv = segMax * weight + src.wavMax * (1.0 - weight)
        val autoGain = if (maxv < 1e-3) 1.0 else Math.pow(0.5 / maxv, req.peakCompensation * 0.01)
        val gain = autoGain * req.volume / 100.0

        val avgF0 = if (src.average > 0) src.average else 0.0
        val formant = Math.pow(2.0, req.gender / 200.0) // >1 lowers formants
        val rnd = java.util.Random(outLen.toLong() * 31 + req.tone)
        var lastMark = -1; var repeat = 0
        var t = 0.0
        var iter = 0
        while (t < outLen) {
            if ((iter++ and 63) == 0) cancel?.check()
            val dstMs = t * 1000.0 / fs
            val srcSample = mapMs(dstMs) * fs / 1000.0
            var k = src.nearestMark(srcSample)
            val voiced = src.markVoiced[k]
            if (k == lastMark) repeat++ else repeat = 0
            if (!voiced && repeat > 0 && src.marks.size > 4) {
                k = (k + rnd.nextInt(5) - 2).coerceIn(0, src.marks.size - 1)
            }
            lastMark = k
            val mark = src.marks[k]
            val pa = src.markPeriod[k].toDouble()
            // target period
            val pt: Double = if (voiced) {
                val idx = dstMs / req.pitchIntervalMs
                val cents = interp(req.pitchCents, idx)
                var f = MusicMath.toneToFreq(req.tone + cents / 100.0)
                if (req.modulation != 0.0 && avgF0 > 0) {
                    val fsrc = src.f0.at(srcSample)
                    if (fsrc > 0) f *= Math.pow(fsrc / avgF0, req.modulation / 100.0)
                }
                (fs / f).coerceIn(pa / 6, pa * 6)
            } else pa
            // grain
            val half = pa.coerceAtLeast(32.0)
            val gHalf = half * (if (voiced) formant else 1.0)
            val n0 = Math.ceil(-gHalf).toInt(); val n1 = Math.floor(gHalf).toInt()
            val center = t
            for (n in n0..n1) {
                val pos = center + n
                val pi = Math.floor(pos).toInt()
                if (pi < 0 || pi >= out.size) continue
                val srcPos = mark + n / (if (voiced) formant else 1.0)
                val si = Math.floor(srcPos).toInt()
                if (si < 0 || si + 1 >= x.size) continue
                val fr = srcPos - si
                val v = x[si] * (1 - fr) + x[si + 1] * fr
                val w = 0.5 + 0.5 * Math.cos(Math.PI * n / gHalf)
                out[pi] += v * w; wsum[pi] += w
            }
            t += if (voiced) pt else pa
        }
        val res = FloatArray(outLen)
        val breath = req.breathiness.coerceIn(0.0, 100.0) / 100.0
        var env = 0.0
        val nr = java.util.Random(7)
        var hp = 0.0; var prevN = 0.0
        for (i in 0 until outLen) {
            var v = out[i] / maxOf(wsum[i], 1.0)
            if (breath > 0) {
                env = 0.995 * env + 0.005 * Math.abs(v)
                val wn = nr.nextGaussian()
                hp = 0.9 * (hp + wn - prevN); prevN = wn
                v = v * (1 - 0.5 * breath) + hp * env * 2.5 * breath
            }
            res[i] = (v * gain).toFloat()
        }
        return res
    }

    private fun interp(a: IntArray, idx: Double): Double {
        if (a.isEmpty()) return 0.0
        val i = Math.floor(idx).toInt().coerceIn(0, a.size - 1)
        val j = (i + 1).coerceAtMost(a.size - 1)
        val f = (idx - i).coerceIn(0.0, 1.0)
        return a[i] + (a[j] - a[i]) * f
    }
}
