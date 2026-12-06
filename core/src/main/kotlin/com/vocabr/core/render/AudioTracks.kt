package com.vocabr.core.render

import com.vocabr.core.audio.WavIO
import com.vocabr.core.music.MusicMath
import com.vocabr.core.music.TimeAxis
import com.vocabr.core.project.Project
import java.io.File

/** Mixes the audible WAV (audio) tracks of a project into a rendered vocal mix. */
object AudioTracks {
    private val cache = object : LinkedHashMap<String, FloatArray>(4, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, FloatArray>?) = size > 3
    }

    fun load(path: String): FloatArray = synchronized(cache) { cache[path] } ?: WavIO.readMono44k(File(path)).also { synchronized(cache) { cache[path] = it } }

    fun mix(project: Project, vocals: RenderResult): RenderResult {
        val audible = project.audibleTracks().filter { it.isAudio }
        if (audible.isEmpty()) return vocals
        val axis = TimeAxis(project.bpm)
        val parts = ArrayList<RenderResult>()
        if (vocals.samples.isNotEmpty()) parts.add(vocals)
        for (t in audible) {
            val f = t.audioFile ?: continue
            val data = try { load(f) } catch (e: Exception) { continue }
            val g = MusicMath.decibelToLinear(t.volume).toFloat()
            parts.add(RenderResult(FloatArray(data.size) { data[it] * g }, axis.tickPosToMsPos(t.audioOffset), 0, 0, emptyList()))
        }
        val m = RenderEngine.mix(parts)
        return RenderResult(m.samples, m.startMs, vocals.phrasesRendered, vocals.phrasesFromCache, vocals.errors)
    }
}
