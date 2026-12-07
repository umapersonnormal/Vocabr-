package com.vokanta.core.render

import com.vokanta.core.audio.WavIO
import com.vokanta.core.music.MusicMath
import com.vokanta.core.music.TimeAxis
import com.vokanta.core.project.Project
import java.io.File

/** Mixes the audible WAV (audio) tracks of a project into a rendered vocal mix. */
object AudioTracks {
    /** Decoded WAV files, bounded by memory (a long WAV is tens of MB as floats). */
    private val cache = object : LinkedHashMap<String, FloatArray>(4, 0.75f, true) {}
    private val budget get() = RenderEngine.heapShare(8, 96)

    fun load(path: String): FloatArray {
        synchronized(cache) { cache[path]?.let { return it } }
        val data = WavIO.readMono44k(File(path))
        synchronized(cache) {
            cache[path] = data
            var used = cache.values.sumOf { it.size * 4L }
            val it = cache.entries.iterator()
            while (used > budget && it.hasNext()) { val e = it.next(); if (e.key == path) continue; used -= e.value.size * 4L; it.remove() }
        }
        return data
    }

    fun clearCache() = synchronized(cache) { cache.clear() }

    fun mix(project: Project, vocals: RenderResult): RenderResult {
        val audible = project.audibleTracks().filter { it.isAudio }
        if (audible.isEmpty()) return vocals
        val axis = TimeAxis(project.bpm)
        class Clip(val data: FloatArray, val startMs: Double, val gain: Float)
        val clips = audible.mapNotNull { t ->
            val f = t.audioFile ?: return@mapNotNull null
            val data = try { load(f) } catch (e: Exception) { return@mapNotNull null } catch (e: OutOfMemoryError) { return@mapNotNull null }
            Clip(data, axis.tickPosToMsPos(t.audioOffset), MusicMath.decibelToLinear(t.volume).toFloat())
        }.filter { it.data.isNotEmpty() }
        if (clips.isEmpty()) return vocals
        val hasVocals = vocals.samples.isNotEmpty()
        var start = clips.minOf { it.startMs }
        var endMs = clips.maxOf { it.startMs + it.data.size / 44.1 }
        if (hasVocals) { start = minOf(start, vocals.startMs); endMs = maxOf(endMs, vocals.startMs + vocals.samples.size / 44.1) }
        // add into the vocal buffer when it already covers the whole song, otherwise into a single new buffer
        val mix = if (hasVocals && vocals.startMs <= start + 1e-9 && vocals.startMs + vocals.samples.size / 44.1 >= endMs - 1e-9) {
            MixBuffer(vocals.startMs, 0).also { it.adopt(vocals.samples) }
        } else {
            MixBuffer(start, Math.round((endMs - start) * 44.1).toInt()).also { if (hasVocals) it.add(vocals.startMs, vocals.samples) }
        }
        for (c in clips) mix.add(c.startMs, c.data) { c.gain.toDouble() }
        return RenderResult(mix.data, mix.startMs, vocals.phrasesRendered, vocals.phrasesFromCache, vocals.errors)
    }
}
