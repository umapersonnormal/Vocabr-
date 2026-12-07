package com.vokanta.core.music

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Musical helpers. Tone numbering follows OpenUtau / MIDI: C4 = 60, A4 = 69 (440 Hz).
 * Ported from OpenUtau.Core/Util/MusicMath.cs (MIT, Copyright (c) 2014 StAkira).
 */
object MusicMath {
    const val TONE_COUNT = 12 * 11
    private val KEY_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)

    fun isBlackKey(tone: Int): Boolean = BLACK[((tone % 12) + 12) % 12]

    fun toneName(tone: Int): String =
        if (tone < 0) "" else KEY_NAMES[tone % 12] + (tone / 12 - 1).toString()

    /** Parses names like "C4", "A#3", "Bb2". Returns -1 when invalid. */
    fun nameToTone(name: String): Int {
        val n = name.trim()
        if (n.length < 2) return -1
        val keyLen = if (n[1] == '#' || n[1] == 'b') 2 else 1
        val key = n.substring(0, keyLen)
        val octave = n.substring(keyLen).toIntOrNull() ?: return -1
        var idx = KEY_NAMES.indexOf(key.uppercase())
        if (idx < 0) {
            if (keyLen == 2 && n[1] == 'b') {
                val base = KEY_NAMES.indexOf(n.substring(0, 1).uppercase())
                if (base < 0) return -1
                idx = base - 1
            } else return -1
        }
        return (octave + 1) * 12 + idx
    }

    /** Parses "C4" or "C1-A#3". */
    fun parseToneRange(range: String): IntRange? {
        val r = range.trim()
        val single = nameToTone(r)
        if (single >= 0) return single..single
        for (i in 1 until r.length - 1) {
            if (r[i] != '-') continue
            val a = nameToTone(r.substring(0, i))
            val b = nameToTone(r.substring(i + 1))
            if (a >= 0 && b >= 0) return a..b
        }
        return null
    }

    fun toneToFreq(tone: Double): Double = 440.0 * 2.0.pow((tone - 69.0) / 12.0)
    fun freqToTone(freq: Double): Double = 69.0 + 12.0 * ln(freq / 440.0) / ln(2.0)

    fun decibelToLinear(db: Double): Double = 10.0.pow(db / 20.0)

    /** Interpolation shapes used by pitch points (io = ease in/out, l = linear, i = ease in, o = ease out). */
    enum class Shape { IO, L, I, O }

    fun interpolateShape(x0: Double, x1: Double, y0: Double, y1: Double, x: Double, shape: Shape): Double {
        if (x1 <= x0) return y1
        val t = ((x - x0) / (x1 - x0)).coerceIn(0.0, 1.0)
        val s = when (shape) {
            Shape.L -> t
            Shape.IO -> (1 - kotlin.math.cos(Math.PI * t)) / 2
            Shape.I -> 1 - kotlin.math.cos(Math.PI * t / 2)
            Shape.O -> kotlin.math.sin(Math.PI * t / 2)
        }
        return y0 + (y1 - y0) * s
    }

    fun quantize(tick: Int, grid: Int): Int = if (grid <= 1) tick else ((tick.toDouble() / grid).roundToInt() * grid)
}
