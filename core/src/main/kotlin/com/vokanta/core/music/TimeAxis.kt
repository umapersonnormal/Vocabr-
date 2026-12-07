package com.vokanta.core.music

/**
 * Converts between ticks and milliseconds. Resolution: 480 ticks per quarter note (as UTAU / OpenUtau).
 * Supports tempo changes (each tempo applies from its tick position onward).
 */
class TimeAxis(tempos: List<Tempo>) {
    data class Tempo(val position: Int, val bpm: Double)

    private class Segment(val tickPos: Int, val msPos: Double, val bpm: Double) {
        val msPerTick: Double get() = 60000.0 / bpm / RESOLUTION
    }

    private val segments: List<Segment>

    init {
        val sorted = (if (tempos.isEmpty()) listOf(Tempo(0, 120.0)) else tempos).sortedBy { it.position }
        val list = ArrayList<Segment>()
        var ms = 0.0
        var prevTick = 0
        var prevBpm = sorted.first().bpm.coerceIn(10.0, 1000.0)
        list.add(Segment(0, 0.0, prevBpm))
        for (t in sorted) {
            val bpm = t.bpm.coerceIn(10.0, 1000.0)
            if (t.position <= 0) {
                list[0] = Segment(0, 0.0, bpm); prevBpm = bpm; continue
            }
            ms += (t.position - prevTick) * 60000.0 / prevBpm / RESOLUTION
            list.add(Segment(t.position, ms, bpm))
            prevTick = t.position
            prevBpm = bpm
        }
        segments = list
    }

    constructor(bpm: Double) : this(listOf(Tempo(0, bpm)))

    private fun segmentAtTick(tick: Double): Segment {
        var s = segments[0]
        for (seg in segments) if (seg.tickPos <= tick) s = seg else break
        return s
    }

    private fun segmentAtMs(ms: Double): Segment {
        var s = segments[0]
        for (seg in segments) if (seg.msPos <= ms) s = seg else break
        return s
    }

    fun tickPosToMsPos(tick: Double): Double {
        val s = segmentAtTick(tick)
        return s.msPos + (tick - s.tickPos) * s.msPerTick
    }

    fun tickPosToMsPos(tick: Int): Double = tickPosToMsPos(tick.toDouble())

    fun msPosToNonExactTickPos(ms: Double): Double {
        val s = segmentAtMs(ms)
        return s.tickPos + (ms - s.msPos) / s.msPerTick
    }

    fun msPosToTickPos(ms: Double): Int = Math.round(msPosToNonExactTickPos(ms)).toInt()

    fun bpmAtTick(tick: Int): Double = segmentAtTick(tick.toDouble()).bpm

    /** Converts a duration in ms starting at [tick] to ticks. */
    fun msToTicksAt(tick: Int, ms: Double): Int =
        msPosToTickPos(tickPosToMsPos(tick) + ms) - tick

    companion object {
        const val RESOLUTION = 480
        fun tempoMsToTick(bpm: Double, ms: Double): Double = ms / (60000.0 / bpm / RESOLUTION)
        fun tempoTickToMs(bpm: Double, tick: Double): Double = tick * 60000.0 / bpm / RESOLUTION
    }
}
