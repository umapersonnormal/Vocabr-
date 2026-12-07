package com.vokanta.core.project

import com.vokanta.core.audio.SampleBank
import com.vokanta.core.phonemizer.JapaneseCVPhonemizer
import com.vokanta.core.render.RenderEngine
import com.vokanta.core.render.RenderPlanner
import com.vokanta.core.testutil.AudioChecks
import com.vokanta.core.testutil.SyntheticVoicebank
import com.vokanta.core.voicebank.VoicebankLoader
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class MultiTrackTest {
    @Test fun saveAndOpenKeepsTracks() {
        val p = Project()
        p.tracks[0].voicebankId = "a"; p.tracks[0].phonemizerId = "ja-cv"
        p.addNote(p.tracks[0], 0, 480, 60, "か")
        val t2 = p.addTrack("Harmonia")
        t2.voicebankId = "b"; t2.phonemizerId = "ja-vcv"; t2.volume = -6.0; t2.mute = true; t2.color = 3
        p.addNote(t2, 0, 960, 64, "あ")
        t2.pitd.set(0, 50.0, 100, 50.0)
        val q = ProjectSerializer.fromJson(ProjectSerializer.toJson(p))
        assertEquals(listOf("Faixa 1", "Harmonia"), q.tracks.map { it.name })
        assertEquals("b", q.tracks[1].voicebankId); assertEquals("ja-vcv", q.tracks[1].phonemizerId)
        assertEquals(-6.0, q.tracks[1].volume, 0.0); assertTrue(q.tracks[1].mute); assertEquals(3, q.tracks[1].color)
        assertEquals("あ", q.tracks[1].notes[0].lyric)
        assertEquals(50.0, q.tracks[1].pitd.sample(50.0), 0.001)
        val ids = q.tracks.flatMap { t -> t.notes.map { it.id } }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(q.newId() > ids.max())
    }

    @Test fun opensVersion1Projects() {
        val v1 = """{"format":"vocab-project","version":1,"name":"velho","bpm":100,"voicebankId":"x","phonemizerId":"ja-cv","trackVolume":-3,
            "curves":[{"abbr":"pitd","xs":[0,5],"ys":[10,10]}],"notes":[{"id":5,"position":0,"duration":480,"tone":62,"lyric":"ら"}]}"""
        val p = ProjectSerializer.fromJson(v1)
        assertEquals(1, p.tracks.size)
        assertEquals("x", p.tracks[0].voicebankId); assertEquals(-3.0, p.tracks[0].volume, 0.0)
        assertEquals("ら", p.tracks[0].notes[0].lyric); assertEquals(10.0, p.tracks[0].pitd.sample(2.0), 0.001)
        assertTrue(p.newId() > 5)
    }

    @Test fun midiTracksBecomeTracks() {
        fun vlq(v: Int) = byteArrayOf(v.toByte())
        fun trk(notes: List<Pair<Int, Int>>): ByteArray {
            val ev = java.io.ByteArrayOutputStream()
            for ((tone, len) in notes) { ev.write(vlq(0)); ev.write(byteArrayOf(0x90.toByte(), tone.toByte(), 100)); ev.write(byteArrayOf(0x83.toByte(), 0x60)); ev.write(byteArrayOf(0x80.toByte(), tone.toByte(), 0)) }
            ev.write(byteArrayOf(0, 0xFF.toByte(), 0x2F, 0))
            val b = ev.toByteArray()
            return "MTrk".toByteArray() + byteArrayOf(0, 0, (b.size shr 8).toByte(), b.size.toByte()) + b
        }
        val head = "MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 1, 0, 2, 0x01, 0xE0.toByte())
        val bytes = head + trk(listOf(60 to 480, 62 to 480)) + trk(listOf(64 to 480))
        val p = MidiImporter.import(bytes)
        assertEquals(2, p.tracks.size)
        assertEquals(listOf(60, 62), p.tracks[0].notes.map { it.tone })
        assertEquals(listOf(64), p.tracks[1].notes.map { it.tone })
    }

    @Test fun mixesTracksAndRespectsMuteSolo() {
        val vb = VoicebankLoader.load(SyntheticVoicebank.create(Files.createTempDirectory("vb").toFile(), "cv").dir)
        val p = Project()
        p.addNote(p.tracks[0], 0, 960, 60, "あ")
        val t2 = p.addTrack()
        p.addNote(t2, 960, 960, 67, "あ")
        val engine = RenderEngine(SampleBank())
        fun render() = engine.renderProject(p.tracks.map { RenderPlanner.plan(p, it, vb, JapaneseCVPhonemizer()) })
        val both = render()
        val off = (-both.startMs * 44.1).toInt()
        assertEquals(60.0, AudioChecks.medianTone(both.samples, off + 8000, off + 36000), 0.4)
        assertEquals(67.0, AudioChecks.medianTone(both.samples, off + 44100 + 8000, off + 44100 + 36000), 0.4)
        t2.mute = true
        val muted = render()
        assertTrue("muted ${muted.samples.size} ${muted.startMs} both ${both.samples.size} ${both.startMs}", muted.samples.size < both.samples.size - 30000)
        t2.mute = false; t2.solo = true
        val solo = render()
        assertTrue("solo starts at ${solo.startMs}", solo.startMs > 900.0)
        assertEquals(67.0, AudioChecks.medianTone(solo.samples, solo.samples.size / 2 - 10000, solo.samples.size / 2 + 10000), 0.4)
    }
}
