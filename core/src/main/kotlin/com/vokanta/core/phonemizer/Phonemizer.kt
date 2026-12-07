package com.vokanta.core.phonemizer

import com.vokanta.core.music.TimeAxis
import com.vokanta.core.util.TextDecoding
import com.vokanta.core.voicebank.Oto
import com.vokanta.core.voicebank.Voicebank

/**
 * Phonemizer API. Kotlin port of OpenUtau.Api.Phonemizer (MIT, Copyright (c) 2014 StAkira).
 * A phonemizer receives a group of notes (a lyric note plus its "+" extender notes) and the
 * neighbouring notes, and returns phonemes (aliases) with tick positions relative to the first note.
 */
data class PhonemeAttributes(
    val index: Int,
    val consonantStretchRatio: Double? = null,
    val toneShift: Int? = null,
    val alternate: Int? = null,
    val voiceColor: String? = null,
)

data class PNote(
    val lyric: String,
    val tone: Int,
    val position: Int,
    val duration: Int,
    val phoneticHint: String? = null,
    val attributes: List<PhonemeAttributes> = emptyList(),
) {
    fun attr(index: Int): PhonemeAttributes? = attributes.firstOrNull { it.index == index }
}

data class Phoneme(
    val phoneme: String,
    val position: Int = 0,
    val index: Int? = null,
    val error: String? = null,
)

class PhonemizerResult(val phonemes: List<Phoneme>)

/** Track-level defaults (OpenUtau "parent" expressions). */
data class PhonemizerContext(
    val velocity: Double = 100.0,
    val toneShift: Int = 0,
    val alternate: Int? = null,
    val voiceColor: String = "",
)

abstract class Phonemizer {
    abstract val id: String
    abstract val name: String
    abstract val tag: String
    open val language: String? = null

    protected lateinit var singer: Voicebank
        private set
    protected var timeAxis: TimeAxis = TimeAxis(120.0)
    var context: PhonemizerContext = PhonemizerContext()

    open fun bindSinger(singer: Voicebank) { this.singer = singer }
    fun setTiming(axis: TimeAxis) { timeAxis = axis }
    open fun setUp(groups: List<List<PNote>>) {}
    open fun cleanUp() {}

    abstract fun process(
        notes: List<PNote>,
        prev: PNote?,
        next: PNote?,
        prevNeighbour: PNote?,
        nextNeighbour: PNote?,
        prevNeighbours: List<PNote>,
    ): PhonemizerResult

    protected fun msToTick(ms: Double): Int = timeAxis.msPosToTickPos(ms)
    protected val bpm: Double get() = timeAxis.bpmAtTick(0)
    protected val singerOrNull: Voicebank? get() = if (this::singer.isInitialized) singer else null
    protected fun tickToMs(tick: Int): Double = timeAxis.tickPosToMsPos(tick)

    fun parentConsonantStretchRatio(): Double = Math.pow(2.0, 1.0 - context.velocity / 100.0)
    fun parentToneShift(): Int = context.toneShift
    fun parentAlternate(): Int? = context.alternate?.takeIf { it != 0 }
    fun parentVoiceColor(): String = context.voiceColor

    protected fun simple(phoneme: String) = PhonemizerResult(listOf(Phoneme(phoneme)))

    /** OpenUtau "CheckOtoUntilHit": first alias (with alternate number, then plain) that exists; colour match preferred. */
    protected fun checkOtoUntilHit(input: List<String>, note: PNote, attrIndex: Int = 0, requireColorMatch: Boolean = false): Oto? {
        val attr = note.attr(attrIndex)
        val color = attr?.voiceColor ?: parentVoiceColor()
        val shift = attr?.toneShift ?: parentToneShift()
        val alt = attr?.alternate ?: parentAlternate()
        val otos = ArrayList<Oto>()
        for (test in input) {
            val withAlt = if (alt != null) singer.tryGetMappedOto(test + alt, note.tone + shift, color) else null
            if (withAlt != null) otos.add(withAlt)
            else singer.tryGetMappedOto(test, note.tone + shift, color)?.let { otos.add(it) }
        }
        if (otos.isEmpty()) return null
        val match = otos.firstOrNull { it.isColorMatch(color) }
        if (requireColorMatch) return match
        return match ?: otos.first()
    }

    override fun toString() = "[$tag] $name"

    companion object {
        fun nfc(s: String) = TextDecoding.nfc(s)

        fun mapPhoneme(phoneme: String, tone: Int, color: String, alt: String, singer: Voicebank): String {
            singer.tryGetMappedOto(phoneme + alt, tone, color)?.let { return it.alias }
            singer.tryGetMappedOto(phoneme, tone, color)?.let { return it.alias }
            return phoneme
        }
    }
}
