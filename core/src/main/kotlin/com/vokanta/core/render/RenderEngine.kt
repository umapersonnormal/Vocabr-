package com.vokanta.core.render

import com.vokanta.core.audio.CancellationToken
import com.vokanta.core.audio.PsolaResampler
import com.vokanta.core.audio.Resampler
import com.vokanta.core.audio.ResamplerRequest
import com.vokanta.core.audio.SampleBank
import com.vokanta.core.music.MusicMath
import com.vokanta.core.music.TimeAxis
import com.vokanta.core.project.Note
import com.vokanta.core.project.PitchPoint
import com.vokanta.core.project.Project
import com.vokanta.core.project.Track

/** 64-bit FNV-1a hasher for cache keys. */
class Hasher {
    var h = -0x340d631b7bdddcdbL
    fun b(v: Int) { h = (h xor (v and 0xff).toLong()) * 0x100000001b3L }
    fun int(v: Int) { b(v); b(v ushr 8); b(v ushr 16); b(v ushr 24) }
    fun long(v: Long) { int(v.toInt()); int((v ushr 32).toInt()) }
    fun dbl(v: Double) = long(java.lang.Double.doubleToLongBits(v))
    fun str(s: String) { int(s.length); for (c in s) { b(c.code); b(c.code ushr 8) } }
}

/** LRU cache of float buffers bounded by total memory. */
class AudioCache(private val budgetBytes: Long) {
    private val map = object : LinkedHashMap<Long, FloatArray>(64, 0.75f, true) {}
    private var used = 0L
    @Synchronized fun get(k: Long): FloatArray? = map[k]
    @Synchronized fun put(k: Long, v: FloatArray) {
        map.put(k, v)?.let { used -= it.size * 4L }
        used += v.size * 4L
        val it = map.entries.iterator()
        while (used > budgetBytes && it.hasNext()) { val e = it.next(); if (e.key == k) continue; used -= e.value.size * 4L; it.remove() }
    }
    @Synchronized fun clear() { map.clear(); used = 0 }
    @Synchronized fun size() = map.size
}

class RenderResult(
    /** Mono samples at 44.1 kHz; sample 0 corresponds to [startMs] on the timeline. */
    val samples: FloatArray,
    val startMs: Double,
    val phrasesRendered: Int,
    val phrasesFromCache: Int,
    val errors: List<String>,
)

/**
 * Mono 44.1 kHz accumulation buffer on the timeline (sample 0 = [startMs]). Phrases are added as soon as they
 * are rendered, so a long song with many tracks needs one song-length buffer instead of one per track.
 */
class MixBuffer(val startMs: Double, capacity: Int) {
    var data = FloatArray(maxOf(capacity, 1))
        private set

    /** Uses [a] (not copied) as the buffer. */
    fun adopt(a: FloatArray) { data = a }

    private fun ensure(n: Int) { if (n > data.size) data = data.copyOf(maxOf(n, data.size + data.size / 4)) }

    /** Adds [a] starting at timeline [ms]; [gain] gives the linear gain at a timeline position (ms), sampled every 64 samples. */
    fun add(ms: Double, a: FloatArray, gain: ((Double) -> Double)? = null) {
        if (a.isEmpty()) return
        val off = Math.round((ms - startMs) * 44.1).toInt()
        ensure(off + a.size)
        val d = data
        var i = 0
        while (i < a.size) {
            val g = gain?.invoke(startMs + (off + i) / 44.1)?.toFloat() ?: 1f
            val e = minOf(i + 64, a.size)
            for (j in i until e) { val o = off + j; if (o >= 0) d[o] += a[j] * g }
            i = e
        }
    }

    fun sanitize() { val d = data; for (i in d.indices) if (d[i].isNaN() || d[i].isInfinite()) d[i] = 0f }
}

/**
 * The synthesis pipeline (OpenUtau ClassicRenderer equivalent):
 * plan (phonemizer + timing) -> per phrase: pitch curve, resampler items (port of ResamplerItem),
 * resampling (cached per item hash), wavtool concatenation (cached per phrase) -> mix with DYN curve and track volume.
 */
class RenderEngine(
    val samples: SampleBank,
    var resampler: Resampler = PsolaResampler(),
    var wavtool: Wavtool = Wavtool(true),
    itemCacheBytes: Long = heapShare(8, 64),
    phraseCacheBytes: Long = heapShare(10, 48),
) {
    private val itemCache = AudioCache(itemCacheBytes)
    private val phraseCache = AudioCache(phraseCacheBytes)

    fun clearCaches() { itemCache.clear(); phraseCache.clear() }

    private class Item(val phone: RPhoneme, val req: () -> ResamplerRequest, val hash: Long, val skipOver: Double, val pitchLeadingMs: Double)

    /** Renders one track (all its notes, or only [onlyNotes]), whatever its mute/solo state. */
    fun render(plan: RenderPlan, cancel: CancellationToken? = null, onlyNotes: Set<Long>? = null, progress: ((Float) -> Unit)? = null): RenderResult =
        renderMix(listOf(plan), cancel, onlyNotes, progress)

    /** Renders every audible track of the project (solo/mute respected) and mixes them. */
    fun renderProject(plans: List<RenderPlan>, cancel: CancellationToken? = null, progress: ((Float) -> Unit)? = null): RenderResult {
        val audible = plans.firstOrNull()?.project?.audibleTracks()?.map { it.id }?.toSet() ?: emptySet()
        return renderMix(plans.filter { it.track.id in audible }, cancel, null, progress)
    }

    private fun renderMix(plans: List<RenderPlan>, cancel: CancellationToken?, onlyNotes: Set<Long>?, progress: ((Float) -> Unit)?): RenderResult {
        val errors = plans.flatMap { pl ->
            pl.phonemes.filter { it.hasError && (onlyNotes == null || it.note.id in onlyNotes) }.map { "${it.note.lyric}: ${it.error}" }
        }
        val work = plans.map { pl ->
            pl to (if (onlyNotes == null) pl.phrases else pl.phrases.map { ph -> ph.filter { it.note.id in onlyNotes } }.filter { it.isNotEmpty() })
        }.filter { it.second.isNotEmpty() }
        if (work.isEmpty()) return RenderResult(FloatArray(0), 0.0, 0, 0, errors)
        val songStart = work.minOf { (_, phs) -> phs.minOf { it.first().positionMs - it.first().preutter } }
        val songEnd = work.maxOf { (_, phs) -> phs.maxOf { ph -> ph.maxOf { it.endMs } } } + 500.0
        val mix = MixBuffer(songStart, msToSample(songEnd - songStart))
        val total = work.sumOf { it.second.size }
        var fromCache = 0
        var done = 0
        for ((plan, phrases) in work) {
            val trackGain = MusicMath.decibelToLinear(plan.track.volume)
            val dyn = plan.track.dyn
            val axis = plan.axis
            val gain: (Double) -> Double = if (dyn.isEmpty) { _ -> trackGain }
            else { ms -> trackGain * MusicMath.decibelToLinear(dyn.sample(axis.msPosToNonExactTickPos(ms))) }
            for (phrase in phrases) {
                cancel?.check()
                val startMs = phrase.first().positionMs - phrase.first().preutter
                val (audio, cached) = renderPhrase(plan, phrase, axis, cancel)
                if (cached) fromCache++
                mix.add(startMs, audio, gain)
                done++
                progress?.invoke(done.toFloat() / total)
            }
        }
        mix.sanitize()
        return RenderResult(mix.data, songStart, total - fromCache, fromCache, errors)
    }

    private fun msToSample(ms: Double) = Math.round(ms * 44.1).toInt()

    /** Renders a phrase; returns audio starting at (first phone position - its preutter). */
    fun renderPhrase(plan: RenderPlan, phrase: List<RPhoneme>, axis: TimeAxis, cancel: CancellationToken?): Pair<FloatArray, Boolean> {
        val first = phrase.first()
        val phraseLeadingMs = first.preutter
        val phraseStartMs = first.positionMs - phraseLeadingMs
        // pitch curve on a 5-tick grid (port of RenderPhrase)
        val pitchStart = Math.floor(axis.msPosToNonExactTickPos(phraseStartMs)).toInt() - 5
        val phraseEndTick = phrase.last().end + 480
        val pitches = computePitch(plan.track, plan.axis, pitchStart, phraseEndTick)
        val items = phrase.map { makeItem(plan, it, axis, pitches, pitchStart) }
        val ph = Hasher()
        ph.str(wavtool.id); ph.dbl(phraseStartMs)
        for (it in items) {
            ph.long(it.hash); ph.dbl(it.phone.positionMs)
            for (k in 0 until 5) { ph.dbl(it.phone.envX[k]); ph.dbl(it.phone.envY[k]) }
        }
        phraseCache.get(ph.h)?.let { return it to true }
        val segments = ArrayList<WavtoolSegment>()
        for (item in items) {
            cancel?.check()
            val res = itemCache.get(item.hash) ?: resampler.resample(item.req(), cancel).also { itemCache.put(item.hash, it) }
            val p = item.phone
            val posMs = p.positionMs - p.preutter - phraseStartMs
            val skipSamples = Math.round(item.skipOver * 44.1).toInt()
            val shift = -p.envX[0]
            val env = (0 until 5).map { k -> EnvPoint((p.envX[k] + shift) * 44.1 + skipSamples, p.envY[k] / 100.0) }
            segments.add(WavtoolSegment(res, Math.round(posMs * 44.1).toInt(), skipSamples, env))
        }
        val audio = wavtool.concatenate(segments) { sample ->
            val ms = phraseStartMs + sample / 44.1
            val tick = axis.msPosToNonExactTickPos(ms)
            val idx = ((tick - pitchStart) / 5).toInt().coerceIn(0, pitches.size - 1)
            MusicMath.toneToFreq(pitches[idx] / 100.0)
        }
        phraseCache.put(ph.h, audio)
        return audio to false
    }

    private fun makeItem(plan: RenderPlan, p: RPhoneme, axis: TimeAxis, pitches: FloatArray, pitchStart: Int): Item {
        val oto = p.oto!!
        val velocity = p.note.velocity
        val stretchRatio = Math.pow(2.0, 1.0 - velocity * 0.01)
        val leadingMs = p.preutter
        var pulledMs = Math.round((leadingMs / stretchRatio - oto.preutter) * 1000.0) / 1000.0
        pulledMs = pulledMs.coerceIn(0.0, maxOf(0.0, oto.offset))
        val offset = oto.offset - pulledMs
        val pitchLeadingMs = (oto.preutter + pulledMs) * stretchRatio
        val skipOver = pitchLeadingMs - leadingMs
        val consonant = oto.consonant + pulledMs
        val cutoff = if (oto.cutoff < 0) oto.cutoff - pulledMs else oto.cutoff
        val durCorrection = p.preutter - p.tailIntrude + p.tailOverlap
        var durRequired = p.endMs - p.positionMs + durCorrection + skipOver
        durRequired = maxOf(durRequired, consonant)
        durRequired = Math.ceil(durRequired / 50.0 + 0.5) * 50.0
        val tempo = axis.bpmAtTick(p.position)
        val pitchCountMs = (p.positionMs + p.envX[4]) - (p.positionMs - pitchLeadingMs)
        val pitchCount = Math.ceil(TimeAxis.tempoMsToTick(tempo, pitchCountMs) / 5.0).toInt().coerceAtLeast(1)
        val pitchIntervalMs = TimeAxis.tempoTickToMs(tempo, 5.0)
        val sampleStartMs = p.positionMs - pitchLeadingMs
        val cents = IntArray(pitchCount) { i ->
            val ms = sampleStartMs + pitchIntervalMs * i
            val idx = ((axis.msPosToNonExactTickPos(ms) - pitchStart) / 5.0).coerceIn(0.0, pitches.size - 1.0)
            val a = Math.floor(idx).toInt(); val b = Math.ceil(idx).toInt()
            val v = pitches[a] + (pitches[b] - pitches[a]) * (idx - a)
            Math.round(v - p.tone * 100).toInt()
        }
        val n = p.note
        val h = Hasher()
        h.str(resampler.id); h.str(oto.file); h.int(p.tone); h.dbl(velocity); h.dbl(n.modulation); h.dbl(n.gender); h.dbl(n.breathiness)
        h.dbl(offset); h.dbl(durRequired); h.dbl(consonant); h.dbl(cutoff); h.dbl(pitchIntervalMs)
        cents.forEach { h.int(it) }
        val file = oto.file
        val req = {
            ResamplerRequest(samples.get(file), offset, consonant, cutoff, durRequired, velocity, p.tone, cents, pitchIntervalMs,
                n.modulation, 100.0, n.gender, n.breathiness)
        }
        return Item(p, req, h.h, skipOver, pitchLeadingMs)
    }

    companion object {
        /** 1/[divisor] of the maximum heap, at most [capMb] MB and at least 8 MB (cache budgets that fit small phones). */
        fun heapShare(divisor: Int, capMb: Long): Long =
            (Runtime.getRuntime().maxMemory() / divisor).coerceIn(8L * 1024 * 1024, capMb * 1024 * 1024)

        /** Sums several renders on a common timeline. */
        fun mix(results: List<RenderResult>): RenderResult {
            val nonEmpty = results.filter { it.samples.isNotEmpty() }
            val errors = results.flatMap { it.errors }
            if (nonEmpty.isEmpty()) return RenderResult(FloatArray(0), 0.0, 0, 0, errors)
            if (nonEmpty.size == 1) return RenderResult(nonEmpty[0].samples, nonEmpty[0].startMs, results.sumOf { it.phrasesRendered }, results.sumOf { it.phrasesFromCache }, errors)
            val start = nonEmpty.minOf { it.startMs }
            var len = 0
            for (r in nonEmpty) len = maxOf(len, Math.round((r.startMs - start) * 44.1).toInt() + r.samples.size)
            val out = FloatArray(len)
            for (r in nonEmpty) {
                val off = Math.round((r.startMs - start) * 44.1).toInt()
                for (i in r.samples.indices) out[off + i] += r.samples[i]
            }
            return RenderResult(out, start, results.sumOf { it.phrasesRendered }, results.sumOf { it.phrasesFromCache }, errors)
        }

        /** Pitch in cents (absolute, tone*100) every 5 ticks from [pitchStart]. Port of RenderPhrase pitch construction. */
        fun computePitch(track: Track, axis: TimeAxis, pitchStart: Int, endTick: Int): FloatArray {
            val all = track.notes
            val notes = all.filter { it.end > pitchStart && it.position < endTick }.sortedBy { it.position }.toMutableList()
            val n = ((endTick - pitchStart) / 5 + 1).coerceAtLeast(1)
            val pitches = FloatArray(n)
            // flat pitches: tone of the note under each point, holding the last tone across gaps
            var lastTone = (notes.firstOrNull { it.end > pitchStart } ?: notes.firstOrNull())?.tone ?: 60
            // tone of the last (in position order) note covering each point; linear in song length
            val cover = IntArray(n) { -1 }
            for (note in notes) {
                val s = Math.max(0, Math.ceil((note.position - pitchStart) / 5.0).toInt())
                val e = Math.min(n - 1, Math.ceil((note.end - pitchStart) / 5.0).toInt() - 1)
                for (i in s..e) cover[i] = note.tone
            }
            for (i in 0 until n) {
                if (cover[i] >= 0) lastTone = cover[i]
                pitches[i] = lastTone * 100f
            }
            // vibrato
            for (note in notes) {
                if (!note.vibrato.enabled) continue
                val durMs = axis.tickPosToMsPos(note.end) - axis.tickPosToMsPos(note.position)
                if (durMs <= 0) continue
                val nPeriod = note.vibrato.period / durMs
                val s = Math.max(0, Math.ceil((note.position - pitchStart) / 5.0).toInt())
                val e = Math.min(n, (note.end - pitchStart) / 5)
                for (i in s until e) {
                    val nPos = (pitchStart + i * 5 - note.position).toDouble() / note.duration
                    pitches[i] += note.vibrato.evaluate(nPos, nPeriod).toFloat()
                }
            }
            // pitch points (bends / portamento)
            for ((ni, note) in notes.withIndex()) {
                val prev = notes.getOrNull(ni - 1)?.takeIf { it.end >= note.position - 1 }
                val pts = pitchPointsOf(note, prev)
                val nodeMs = axis.tickPosToMsPos(note.position)
                val points = pts.map { pp ->
                    Triple(axis.msPosToTickPos(nodeMs + pp.x).toDouble(), pp.y * 10 + note.tone * 100, pp.shape)
                }.toMutableList()
                if (points.isEmpty()) continue
                if (points[0].first > note.position) points.add(0, Triple(note.position.toDouble(), points[0].second, MusicMath.Shape.IO))
                if (points.last().first < note.end) points.add(Triple(note.end.toDouble(), points.last().second, MusicMath.Shape.IO))
                var i = Math.max(0, ((points[0].first - pitchStart) / 5).toInt())
                for (k in 0 until points.size - 1) {
                    val p0 = points[k]; val p1 = points[k + 1]
                    var x = pitchStart + i * 5
                    while (x < p1.first && i < n) {
                        val pitch = MusicMath.interpolateShape(p0.first, p1.first, p0.second, p1.second, x.toDouble(), p0.third)
                        val base = if (prev != null && x < prev.end) prev.tone * 100.0 else note.tone * 100.0
                        pitches[i] += (pitch - base).toFloat()
                        i++; x += 5
                    }
                }
            }
            // PITD
            val pitd = track.pitd
            if (!pitd.isEmpty) for (i in 0 until n) pitches[i] += pitd.sample((pitchStart + i * 5).toDouble()).toFloat()
            return pitches
        }


        const val PORTAMENTO_START = -40.0
        const val PORTAMENTO_LENGTH = 80.0

        /** Explicit pitch points, or the default portamento from an adjacent previous note (OpenUtau default 80 / -40). */
        fun pitchPointsOf(note: Note, prev: Note?): List<PitchPoint> {
            if (!note.pitchAuto && note.pitchPoints.isNotEmpty()) return note.pitchPoints
            if (prev == null || prev.tone == note.tone) return emptyList()
            return listOf(
                PitchPoint(PORTAMENTO_START, ((prev.tone - note.tone) * 10).toDouble(), MusicMath.Shape.IO),
                PitchPoint(PORTAMENTO_START + PORTAMENTO_LENGTH, 0.0, MusicMath.Shape.IO),
            )
        }
    }
}
