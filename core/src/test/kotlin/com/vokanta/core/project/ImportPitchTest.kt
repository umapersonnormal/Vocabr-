package com.vokanta.core.project

import com.vokanta.core.audio.WavIO
import com.vokanta.core.render.AudioTracks
import com.vokanta.core.render.RenderResult
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ImportPitchTest {
    private val vsq4 = """<?xml version="1.0" encoding="UTF-8" standalone="no"?>
<vsq4 xmlns="http://www.yamaha.co.jp/vocaloid/schema/vsq4/"><masterTrack><resolution>480</resolution><preMeasure>1</preMeasure>
<timeSig><m>0</m><nu>4</nu><de>4</de></timeSig><tempo><t>0</t><v>14000</v></tempo></masterTrack>
<vsTrack><tNo>0</tNo><name><![CDATA[Melody]]></name><vsPart><t>1920</t><playTime>1920</playTime>
<cc><t>0</t><v id="S">2</v></cc><cc><t>480</t><v id="P">4096</v></cc><cc><t>960</t><v id="P">0</v></cc>
<note><t>0</t><dur>480</dur><n>60</n><v>64</v><y><![CDATA[ka]]></y></note>
<note><t>480</t><dur>480</dur><n>62</n><v>64</v><y><![CDATA[-]]></y></note>
</vsPart></vsTrack></vsq4>"""

    @Test fun vsqxNotesTempoAndPitch() {
        val p = VsqxImporter.import(vsq4.toByteArray())
        assertEquals(140.0, p.bpm, 0.0)
        val t = p.tracks.single()
        assertEquals("Melody", t.name)
        assertEquals(listOf(0, 480), t.notes.map { it.position })
        assertEquals(listOf("ka", "+"), t.notes.map { it.lyric })
        // PIT 4096 with PBS 2 = +1 semitone between ticks 480 and 960
        assertEquals(100.0, t.pitd.sample(600.0), 0.01)
        assertEquals(0.0, t.pitd.sample(200.0), 0.01)
        assertEquals(0.0, t.pitd.sample(1100.0), 0.01)
    }

    @Test fun userVsqxIfPresent() {
        val f = File("/root/.claude/uploads/485970b4-1280-5a24-92f0-e9fb4b86237d/06e354df-Hatsune_Miku_no_shoushitsu.vsqx")
        org.junit.Assume.assumeTrue(f.isFile)
        val p = VsqxImporter.import(f.readBytes())
        println("vsqx: bpm=${p.bpm} tracks=${p.tracks.map { "${it.name}:${it.notes.size} pitd=${it.pitd.xs.size}" }} first=${p.tracks[0].notes.take(3).map { "${it.position}/${it.lyric}/${it.tone}" }}")
        assertTrue(p.tracks.sumOf { it.notes.size } > 1000)
        assertTrue(p.tracks.any { !it.pitd.isEmpty })
        val q = ProjectSerializer.fromJson(ProjectSerializer.toJson(p))
        assertEquals(p.tracks[0].pitd.xs.size, q.tracks[0].pitd.xs.size)
    }

    @Test fun ustxPitdCurveAndUstMode1() {
        val ustx = """name: x
bpm: 120
resolution: 480
voice_parts:
- track_no: 0
  position: 0
  notes:
  - {position: 0, duration: 960, tone: 60, lyric: a, pitch: {data: [{x: -40, y: -20, shape: io}, {x: 40, y: 0, shape: io}]}}
  curves:
  - {abbr: pitd, xs: [100, 200], ys: [50, 50]}
"""
        val p = UstxImporter.import(ustx)
        val n = p.tracks[0].notes[0]
        assertFalse(n.pitchAuto); assertEquals(2, n.pitchPoints.size); assertEquals(-20.0, n.pitchPoints[0].y, 0.0)
        assertEquals(50.0, p.tracks[0].pitd.sample(150.0), 0.01)
        val ust = "[#SETTING]\nTempo=120\n[#0000]\nLength=480\nLyric=a\nNoteNum=60\nPBStart=0\nPitchBend=0,30,30,30\n".toByteArray()
        val u = UstImporter.import(ust)
        assertEquals(30.0, u.tracks[0].pitd.sample(10.0), 0.01)
    }

    @Test fun audioTrackIsMixedAndSaved() {
        val wav = File.createTempFile("bgaudio", ".wav")
        WavIO.write(wav, FloatArray(44100) { 0.25f }, 44100, 16)
        val p = Project()
        val t = p.addTrack("bg"); t.audioFile = wav.path; t.audioOffset = 960
        val q = ProjectSerializer.fromJson(ProjectSerializer.toJson(p))
        assertEquals(wav.path, q.tracks[1].audioFile); assertEquals(960, q.tracks[1].audioOffset)
        val r = AudioTracks.mix(q, RenderResult(FloatArray(0), 0.0, 0, 0, emptyList()))
        assertEquals(1000.0, r.startMs, 0.5)
        assertEquals(44100, r.samples.size)
        assertEquals(0.25f, r.samples[1000], 0.01f)
        q.tracks[1].mute = true
        assertEquals(0, AudioTracks.mix(q, RenderResult(FloatArray(0), 0.0, 0, 0, emptyList())).samples.size)
    }
}
