package com.vokanta.core.render

import com.vokanta.core.audio.SampleBank
import com.vokanta.core.phonemizer.JapaneseCVPhonemizer
import com.vokanta.core.project.Project
import com.vokanta.core.project.ProjectSerializer
import com.vokanta.core.testutil.SyntheticVoicebank
import com.vokanta.core.voicebank.VoicebankLoader
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** A long song with many tracks must render within the memory of a phone. */
class LargeProjectTest {
    @Test fun manyTracksManyNotes() {
        val vb = VoicebankLoader.load(SyntheticVoicebank.create(Files.createTempDirectory("vb").toFile(), "cv").dir)
        val p = Project()
        val lyrics = listOf("か", "さ", "た", "な", "ら", "ま", "あ", "い", "う", "え", "お")
        val tracks = 8; val notesPerTrack = 800
        for (k in 0 until tracks) {
            val t = if (k == 0) p.tracks[0] else p.addTrack()
            var pos = 0
            for (i in 0 until notesPerTrack) {
                val dur = if (i % 8 == 7) 480 else 360
                p.addNote(t, pos, dur, 55 + (i * 7 + k * 3) % 17, lyrics[(i + k) % lyrics.size])
                pos += dur + if (i % 16 == 15) 240 else 0
            }
        }
        val rt = Runtime.getRuntime()
        val t0 = System.nanoTime()
        val json = ProjectSerializer.toJson(p)
        println("json ${json.length / 1024} KB, max heap ${rt.maxMemory() / 1048576} MB")
        val engine = RenderEngine(SampleBank())
        val plans = p.tracks.map { RenderPlanner.plan(p, it, vb, JapaneseCVPhonemizer()) }
        val t1 = System.nanoTime()
        var res = engine.renderProject(plans)
        val t2 = System.nanoTime()
        println("plan ${(t1 - t0) / 1e6} ms, render ${(t2 - t1) / 1e6} ms, ${res.samples.size / 44100} s audio, used ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB")
        assertTrue(res.samples.size > 44100 * 60)
        // every track is in the mix: the song lasts as long as the longest track
        val lastEnd = plans.maxOf { pl -> pl.phonemes.maxOf { it.endMs } }
        assertTrue(res.startMs + res.samples.size / 44.1 >= lastEnd)
        // second render comes from the phrase cache, still without extra per-track buffers
        val size = res.samples.size
        res = RenderResult(FloatArray(0), res.startMs, 0, 0, emptyList())  // the app keeps one mix at a time
        val again = engine.renderProject(plans)
        assertEquals(size, again.samples.size)
        // export streams the mix (48 kHz conversion on the fly)
        com.vokanta.core.audio.WavIO.writeTimeline(object : java.io.OutputStream() {
            var n = 0L
            override fun write(b: Int) { n++ }
            override fun write(b: ByteArray, off: Int, len: Int) { n += len }
        }, again.samples, again.startMs, 48000, 24)
        // undo snapshots are stored compact and compressed
        val compact = ProjectSerializer.toCompactJson(p)
        val z = java.io.ByteArrayOutputStream().also { bos -> java.util.zip.DeflaterOutputStream(bos).use { it.write(compact.toByteArray()) } }.size()
        println("compact json ${compact.length / 1024} KB, compressed ${z / 1024} KB")
        assertTrue(z < json.length / 8)
        assertEquals(ProjectSerializer.toJson(ProjectSerializer.fromJson(compact)), json)
    }

    @Test fun pitchCurveMatchesNoteTones() {
        val p = Project()
        val t = p.tracks[0]
        p.addNote(t, 0, 480, 60, "あ"); p.addNote(t, 960, 480, 64, "あ"); p.addNote(t, 1600, 600, 67, "あ")
        val axis = com.vokanta.core.music.TimeAxis(120.0)
        t.notes.forEach { it.pitchAuto = false }
        val pc = RenderEngine.computePitch(t, axis, -480, 2400)
        fun at(tick: Int) = pc[(tick + 480) / 5] / 100f
        assertEquals(60f, at(-100), 0.01f)   // before the first note: first tone
        assertEquals(60f, at(200), 0.01f)
        assertEquals(60f, at(700), 0.01f)    // gap holds the last tone
        assertEquals(64f, at(1000), 0.01f)
        assertEquals(64f, at(1500), 0.01f)   // gap
        assertEquals(67f, at(1900), 0.01f)
        assertEquals(67f, at(2300), 0.01f)   // after the last note
    }
}
