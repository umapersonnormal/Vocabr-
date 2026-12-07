package com.vokanta.core.project

import com.vokanta.core.music.MusicMath

/** Vibrato, same parameters and semantics as OpenUtau UVibrato. */
data class Vibrato(
    /** Percentage of note length (0 = off). */
    var length: Double = 0.0,
    /** Period in ms (speed). */
    var period: Double = 175.0,
    /** Depth in cents. */
    var depth: Double = 25.0,
    /** Fade-in, % of vibrato length. */
    var fadeIn: Double = 10.0,
    /** Fade-out, % of vibrato length. */
    var fadeOut: Double = 10.0,
    /** Phase shift, % of period. */
    var shift: Double = 0.0,
    /** Vertical drift, % of depth. */
    var drift: Double = 0.0,
    /** Volume link, %. */
    var volLink: Double = 0.0,
) {
    val enabled get() = length > 0.0

    /** Returns pitch offset in cents at normalized position nPos (0..1 in note). Port of UVibrato.Evaluate. */
    fun evaluate(nPos: Double, nPeriod: Double): Double {
        val nStart = 1.0 - length / 100.0
        val nIn = length / 100.0 * fadeIn / 100.0
        val nInPos = nStart + nIn
        val nOut = length / 100.0 * fadeOut / 100.0
        val nOutPos = 1.0 - nOut
        val t = (nPos - nStart) / nPeriod + shift / 100.0
        var y = Math.sin(2 * Math.PI * t) * depth + (depth / 100.0 * drift)
        if (nPos < nStart) y = 0.0
        else if (nPos < nInPos && nIn > 0) y *= (nPos - nStart) / nIn
        else if (nPos > nOutPos && nOut > 0) y *= (1.0 - nPos) / nOut
        return y
    }

    /** Port of UVibrato.EvaluateVolume: gain multiplier. */
    fun evaluateVolume(nPos: Double, nPeriod: Double): Double {
        val nStart = 1.0 - length / 100.0
        val nIn = length / 100.0 * fadeIn / 100.0
        val nInPos = nStart + nIn
        val nOut = length / 100.0 * fadeOut / 100.0
        val nOutPos = 1.0 - nOut
        var sh = shift; var vl = volLink
        if (vl < 0) { sh += 50; if (sh > 100) sh -= 100; vl = -vl }
        val t = (nPos - nStart) / nPeriod + sh / 100.0
        var reduction = (-Math.sin(2 * Math.PI * t) / 2 + 0.3) * vl / 100.0
        if (nPos < nStart) reduction = 0.0
        else if (nPos < nInPos && nIn > 0) reduction *= (nPos - nStart) / nIn
        else if (nPos > nOutPos && nOut > 0) reduction *= (1.0 - nPos) / nOut
        return 1 - reduction
    }
}

/** Pitch bend point: x = ms relative to the note start, y = tenths of a semitone relative to the note (OpenUtau units). */
data class PitchPoint(var x: Double, var y: Double, var shape: MusicMath.Shape = MusicMath.Shape.IO)

data class PhonemeOverride(
    var index: Int,
    var phoneme: String? = null,
    /** Tick offset of the phoneme position. */
    var offset: Int? = null,
    var preutterDelta: Double? = null,
    var overlapDelta: Double? = null,
) {
    val isEmpty get() = phoneme.isNullOrBlank() && offset == null && preutterDelta == null && overlapDelta == null
}

class Note(
    var id: Long,
    var position: Int,
    var duration: Int,
    var tone: Int,
    var lyric: String,
) {
    var phoneticHint: String? = null
    /** Consonant velocity (VEL), 0..200, 100 = original. */
    var velocity: Double = 100.0
    /** Volume (VOL), 0..200 %. */
    var volume: Double = 100.0
    /** Modulation (MOD), 0..100 %: how much of the sample's own pitch fluctuation is kept. */
    var modulation: Double = 0.0
    /** Attack (ATK) and decay (DEC), as OpenUtau. */
    var attack: Double = 100.0
    var decay: Double = 0.0
    /** Gender / formant shift, cents-like units -100..100 (UTAU 'g' flag). */
    var gender: Double = 0.0
    /** Breathiness 0..100 (adds aspiration noise). */
    var breathiness: Double = 0.0
    var voiceColor: String? = null
    var vibrato = Vibrato()
    /** When true the pitch points are generated automatically (portamento from the previous note). */
    var pitchAuto: Boolean = true
    val pitchPoints = ArrayList<PitchPoint>()
    val overrides = ArrayList<PhonemeOverride>()

    val end get() = position + duration

    fun override(index: Int): PhonemeOverride? = overrides.firstOrNull { it.index == index }
    fun getOrCreateOverride(index: Int): PhonemeOverride = override(index) ?: PhonemeOverride(index).also { overrides.add(it) }

    fun copy(newId: Long = id): Note = Note(newId, position, duration, tone, lyric).also { n ->
        n.phoneticHint = phoneticHint; n.velocity = velocity; n.volume = volume; n.modulation = modulation
        n.attack = attack; n.decay = decay; n.gender = gender; n.breathiness = breathiness; n.voiceColor = voiceColor
        n.vibrato = vibrato.copy(); n.pitchAuto = pitchAuto
        pitchPoints.forEach { n.pitchPoints.add(it.copy()) }
        overrides.forEach { n.overrides.add(it.copy()) }
    }
}

/** A curve sampled at tick positions (linear interpolation), e.g. PITD (cents) or DYN (dB). */
class Curve(val abbr: String, val defaultValue: Double, val min: Double, val max: Double) {
    val xs = ArrayList<Int>()
    val ys = ArrayList<Double>()
    val isEmpty get() = xs.isEmpty() || ys.all { it == defaultValue }

    fun sample(tick: Double): Double {
        if (xs.isEmpty()) return defaultValue
        if (tick < xs[0] - 5 || tick > xs.last() + 5) return defaultValue
        if (tick <= xs[0]) return ys[0]
        if (tick >= xs.last()) return ys.last()
        var idx = xs.binarySearch(Math.floor(tick).toInt())
        if (idx < 0) idx = -idx - 2
        if (idx >= xs.size - 1) return ys.last()
        val x0 = xs[idx]; val x1 = xs[idx + 1]
        if (x1 - x0 > 10) return defaultValue
        return ys[idx] + (ys[idx + 1] - ys[idx]) * (tick - x0) / (x1 - x0)
    }

    /** Sets values on the [x0,x1] range with linear interpolation (drawing). Points are on a 5-tick grid. */
    fun set(x0: Int, y0: Double, x1: Int, y1: Double) {
        val a = minOf(x0, x1) / 5 * 5; val b = maxOf(x0, x1) / 5 * 5
        val ya = if (x0 <= x1) y0 else y1; val yb = if (x0 <= x1) y1 else y0
        var x = a
        while (x <= b) {
            val y = (if (b == a) yb else ya + (yb - ya) * (x - a) / (b - a)).coerceIn(min, max)
            val idx = xs.binarySearch(x)
            if (idx >= 0) ys[idx] = y else { xs.add(-idx - 1, x); ys.add(-idx - 1, y) }
            x += 5
        }
    }

    fun reset(x0: Int, x1: Int) {
        val a = minOf(x0, x1); val b = maxOf(x0, x1)
        var i = 0
        while (i < xs.size) { if (xs[i] in a..b) { xs.removeAt(i); ys.removeAt(i) } else i++ }
    }

    fun copyFrom(o: Curve) { xs.clear(); ys.clear(); xs.addAll(o.xs); ys.addAll(o.ys) }
}

class RenderSettings(var sampleRate: Int = 44100, var bitDepth: Int = 16)

/**
 * One voice track: its own voicebank, phonemizer, notes, curves and mixer settings.
 * Note ids are allocated by the owning [Project] so they are unique across tracks.
 */
class Track(var id: Long, var name: String) {
    var voicebankId: String? = null
    var phonemizerId: String? = null
    /** Volume in dB (mixer fader). */
    var volume: Double = 0.0
    var mute: Boolean = false
    var solo: Boolean = false
    /** Index in the UI colour palette. */
    var color: Int = 0
    /** Default consonant velocity for new notes. */
    var defaultVelocity: Double = 100.0
    /** Audio (WAV) track: path of the imported file (copied into app storage) and its start tick. Null = vocal track. */
    var audioFile: String? = null
    var audioOffset: Int = 0
    val isAudio get() = audioFile != null
    val notes = ArrayList<Note>()
    val pitd = Curve("pitd", 0.0, -1200.0, 1200.0)
    val dyn = Curve("dyn", 0.0, -24.0, 12.0)

    fun sortNotes() = notes.sortWith(compareBy({ it.position }, { it.tone }))
    val endTick get() = notes.maxOfOrNull { it.end } ?: 0
}

class Project {
    var name: String = "Novo projeto"
    var bpm: Double = 120.0
    var beatPerBar: Int = 4
    var beatUnit: Int = 4
    var resamplerId: String = "psola"
    var wavtoolId: String = "convergence"
    val render = RenderSettings()
    val tracks = ArrayList<Track>()
    private var nextId = 1L

    init { tracks.add(Track(newId(), "Faixa 1")) }

    fun newId(): Long = nextId++
    fun ensureIds() {
        val maxId = (tracks.flatMap { t -> t.notes.map { it.id } + t.id }.maxOrNull() ?: 0L)
        nextId = maxOf(nextId, maxId + 1)
    }

    val ticksPerBar get() = 480 * 4 * beatPerBar / beatUnit
    val endTick get() = tracks.maxOfOrNull { it.endTick } ?: 0

    fun trackOf(note: Note): Track? = tracks.firstOrNull { t -> t.notes.any { it === note } }
    fun trackById(id: Long): Track? = tracks.firstOrNull { it.id == id }

    fun addTrack(name: String = "Faixa ${tracks.size + 1}"): Track {
        val used = tracks.map { it.color }.toSet()
        val t = Track(newId(), name)
        t.color = (0 until 8).firstOrNull { it !in used } ?: (tracks.size % 8)
        tracks.add(t)
        return t
    }

    fun addNote(track: Track, position: Int, duration: Int, tone: Int, lyric: String): Note =
        Note(newId(), position, duration, tone, lyric).also { it.velocity = track.defaultVelocity; track.notes.add(it); track.sortNotes() }

    /** Tracks that are audible in the mix (solo wins over mute). */
    fun audibleTracks(): List<Track> {
        val solo = tracks.filter { it.solo }
        return if (solo.isNotEmpty()) solo else tracks.filter { !it.mute }
    }
}
