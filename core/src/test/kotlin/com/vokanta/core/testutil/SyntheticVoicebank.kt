package com.vokanta.core.testutil

import com.vokanta.core.audio.WavIO
import com.vokanta.core.util.TextDecoding
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Generates a small, legally redistributable UTAU voicebank by formant synthesis (no third-party audio).
 * Creates CV aliases (with "- CV" variants), optional VCV ("a か") and VC ("a k") aliases,
 * Shift_JIS character.txt / oto.ini and 44.1 kHz 16-bit WAV files.
 */
object SyntheticVoicebank {
    private val formants = mapOf(
        'a' to doubleArrayOf(800.0, 1200.0, 2500.0), 'i' to doubleArrayOf(300.0, 2300.0, 3000.0),
        'u' to doubleArrayOf(350.0, 1300.0, 2400.0), 'e' to doubleArrayOf(500.0, 1900.0, 2600.0),
        'o' to doubleArrayOf(500.0, 900.0, 2400.0), 'n' to doubleArrayOf(250.0, 1500.0, 2500.0),
    )
    val kana = linkedMapOf(
        "あ" to ("" to 'a'), "い" to ("" to 'i'), "う" to ("" to 'u'), "え" to ("" to 'e'), "お" to ("" to 'o'),
        "か" to ("k" to 'a'), "き" to ("k" to 'i'), "く" to ("k" to 'u'), "け" to ("k" to 'e'), "こ" to ("k" to 'o'),
        "さ" to ("s" to 'a'), "し" to ("sh" to 'i'), "す" to ("s" to 'u'), "せ" to ("s" to 'e'), "そ" to ("s" to 'o'),
        "た" to ("t" to 'a'), "て" to ("t" to 'e'), "と" to ("t" to 'o'),
        "な" to ("n" to 'a'), "に" to ("n" to 'i'), "ぬ" to ("n" to 'u'), "ね" to ("n" to 'e'), "の" to ("n" to 'o'),
        "ら" to ("r" to 'a'), "り" to ("r" to 'i'), "る" to ("r" to 'u'), "れ" to ("r" to 'e'), "ろ" to ("r" to 'o'),
        "ま" to ("m" to 'a'), "ん" to ("" to 'n'),
    )

    fun vowel(f0: Double, v: Char, ms: Double, rnd: java.util.Random): FloatArray {
        val n = (ms * 44.1).toInt()
        val out = FloatArray(n)
        val f = formants[v]!!
        // glottal source: band-limited sawtooth-like pulse train with slight jitter/vibrato
        var phase = 0.0
        val src = DoubleArray(n)
        for (i in 0 until n) {
            val fi = f0 * (1 + 0.004 * sin(2 * PI * 5.5 * i / 44100.0)) * (1 + 0.002 * rnd.nextGaussian())
            phase += fi / 44100.0
            if (phase >= 1) phase -= 1
            src[i] = (1 - 2 * phase) * 0.6 + 0.02 * rnd.nextGaussian()
        }
        var y = src
        for ((k, fc) in f.withIndex()) y = resonator(y, fc, 80.0 + 40 * k, if (k == 0) 1.0 else 0.6 / k)
        for (i in 0 until n) out[i] = y[i].toFloat()
        return normalize(out, 0.5f)
    }

    private fun resonator(x: DoubleArray, fc: Double, bw: Double, g: Double): DoubleArray {
        val r = exp(-PI * bw / 44100.0)
        val a1 = -2 * r * Math.cos(2 * PI * fc / 44100.0); val a2 = r * r
        val y = DoubleArray(x.size)
        var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) { val v = (1 - r) * x[i] * g * 8 - a1 * y1 - a2 * y2; y[i] = v; y2 = y1; y1 = v }
        return y
    }

    private fun normalize(a: FloatArray, peak: Float): FloatArray {
        val m = a.maxOfOrNull { Math.abs(it) } ?: 0f
        if (m > 0) for (i in a.indices) a[i] = a[i] / m * peak
        return a
    }

    private fun consonant(c: String, rnd: java.util.Random): FloatArray {
        val ms = when (c) { "s", "sh" -> 110.0; "k", "t" -> 45.0; "n", "m" -> 60.0; "r" -> 30.0; else -> 0.0 }
        val n = (ms * 44.1).toInt()
        val out = FloatArray(n)
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            out[i] = when (c) {
                "s", "sh" -> { val w = rnd.nextGaussian(); val hp = w - lp; lp = w; (hp * 0.15 * sin(PI * t)).toFloat() }
                "k", "t" -> if (t < 0.6) 0f else (rnd.nextGaussian() * 0.25 * (1 - t) * 2.5).toFloat()
                "n", "m" -> (0.2 * sin(2 * PI * 220.0 * i / 44100.0) * sin(PI * t)).toFloat()
                "r" -> (0.15 * sin(2 * PI * 220.0 * i / 44100.0)).toFloat()
                else -> 0f
            }
        }
        return out
    }

    class Created(val dir: File, val f0: Double)

    /** @param style "cv", "vcv" or "cvvc". */
    fun create(dir: File, style: String = "cv", f0: Double = 220.0, name: String = "テスト音源"): Created {
        dir.mkdirs()
        File(dir, "character.txt").writeBytes("name=$name\nauthor=Vokanta tests\n".toByteArray(TextDecoding.SHIFT_JIS))
        val oto = StringBuilder()
        val rnd = java.util.Random(42)
        val lead = 60.0
        for ((k, cv) in kana) {
            val (c, v) = cv
            val cons = consonant(c, rnd)
            val vow = vowel(f0, v, 900.0, rnd)
            val silence = FloatArray((lead * 44.1).toInt())
            val all = silence + cons + vow + FloatArray((60 * 44.1).toInt())
            val wav = "_$k.wav"
            WavIO.write(File(dir, wav), all, 44100, 16)
            val consMs = cons.size / 44.1
            val pre = consMs.coerceAtLeast(5.0)
            val offset = lead - 10
            val consonantLen = pre + 10 + 60
            val cutoff = -(10 + consMs + 800)
            val ovl = if (c.isEmpty()) 5.0 else minOf(pre / 2, 20.0)
            oto.append("$wav=$k,$offset,$consonantLen,$cutoff,${pre + 10},$ovl\n")
            oto.append("$wav=- $k,$offset,$consonantLen,$cutoff,${pre + 10},$ovl\n")
            if (style == "vcv") for (pv in listOf('a', 'i', 'u', 'e', 'o', 'n')) {
                val pvs = if (pv == 'n') "n" else pv.toString()
                // VCV sample: previous vowel + CV
                val vv = vowel(f0, pv, 250.0, rnd)
                val vcv = silence + vv + cons + vow + FloatArray((60 * 44.1).toInt())
                val w = "${pvs}_$k.wav"
                WavIO.write(File(dir, w), vcv, 44100, 16)
                val o2 = lead + 100
                oto.append("$w=$pvs $k,$o2,${150 + consMs + 60},${-(150 + consMs + 800)},${150 + consMs},80\n")
            }
        }
        if (style == "cvvc") {
            for (pv in listOf('a', 'i', 'u', 'e', 'o', 'n')) for (c in listOf("k", "s", "t", "n", "r", "m")) {
                val vv = vowel(f0, pv, 300.0, rnd)
                val cc = consonant(c, rnd)
                val w = "vc_${pv}_$c.wav"
                WavIO.write(File(dir, w), FloatArray(2205) + vv + cc + FloatArray(2205), 44100, 16)
                oto.append("$w=$pv $c,${50.0 + 100},${150.0 + 50},${-(200.0 + cc.size / 44.1)},150,40\n")
            }
        }
        File(dir, "oto.ini").writeBytes(oto.toString().toByteArray(TextDecoding.SHIFT_JIS))
        return Created(dir, f0)
    }
}
