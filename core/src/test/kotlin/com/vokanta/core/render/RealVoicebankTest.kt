package com.vokanta.core.render

import com.vokanta.core.audio.SampleBank
import com.vokanta.core.audio.WavIO
import com.vokanta.core.phonemizer.PhoneticSystemDetector
import com.vokanta.core.phonemizer.PhonemizerRegistry
import com.vokanta.core.project.Project
import com.vokanta.core.testutil.AudioChecks
import com.vokanta.core.voicebank.VoicebankInstaller
import com.vokanta.core.voicebank.VoicebankLoader
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * End-to-end test with a real third-party voicebank supplied by the user. The bank is NOT part of the
 * repository (its license forbids redistribution); the test runs only when VOKANTA_REAL_VOICEBANK_ZIP points to it.
 */
class RealVoicebankTest {
    @Test fun realBankSings() {
        val zipPath = System.getenv("VOKANTA_REAL_VOICEBANK_ZIP")
        assumeTrue(zipPath != null && File(zipPath).isFile)
        val lib = Files.createTempDirectory("lib").toFile()
        val t0 = System.currentTimeMillis()
        val installed = VoicebankInstaller(lib).installZip(File(zipPath!!))
        val vb = VoicebankLoader.load(installed.installedDirs[0])
        println("install+load ${System.currentTimeMillis() - t0} ms: ${vb.name}, otos=${vb.otos.size}, sets=${vb.otoSets.map { it.name }}, errors=${vb.errors.size}, warnings=${vb.warnings}, unknown=${vb.unknownFiles}")
        val report = PhoneticSystemDetector.analyze(vb)
        println("detected ${report.system} cv=${report.cvCount} vcv=${report.vcvCount} vc=${report.vcCount}: ${report.explanation}")
        assertEquals("ja-cv", report.phonemizerId)
        val p = Project(); p.bpm = 120.0
        val melody = listOf(60 to "か", 62 to "さ", 64 to "ね", 65 to "て", 67 to "と", 67 to "う", 65 to "た", 64 to "う", 62 to "よ", 60 to "ra")
        var pos = 0
        for ((tone, l) in melody) { p.addNote(p.tracks[0], pos, 480, tone, l); pos += 480 }
        p.tracks[0].notes.last().duration = 960
        p.tracks[0].notes.last().vibrato.length = 60.0
        val plan = RenderPlanner.plan(p, vb, PhonemizerRegistry.create(report.phonemizerId))
        println("aliases: " + plan.phonemes.joinToString { "${it.phoneme}[pre=${"%.1f".format(it.preutter)} ov=${"%.1f".format(it.overlap)}]" })
        assertTrue(plan.missing.isEmpty())
        val engine = RenderEngine(SampleBank())
        val t1 = System.currentTimeMillis()
        val r = engine.render(plan)
        println("render ${System.currentTimeMillis() - t1} ms, ${r.samples.size / 44100.0} s")
        assertTrue(AudioChecks.allFinite(r.samples))
        assertTrue(AudioChecks.rms(r.samples) > 0.02)
        val off = (-r.startMs * 44.1).toInt()
        for ((i, n) in p.tracks[0].notes.withIndex()) {
            val s = off + (n.position / 960.0 * 44100).toInt() + 6000
            val e = off + (n.end / 960.0 * 44100).toInt() - 4000
            val tone = AudioChecks.medianTone(r.samples, s, e)
            println("note $i ${n.lyric} target ${n.tone} got ${"%.2f".format(tone)}")
            assertEquals(n.tone.toDouble(), tone, 0.5)
        }
        val out = File(System.getProperty("user.dir"), "build/real-voicebank-e2e.wav")
        WavIO.write(out, r.samples, 44100, 16)
        println("wrote $out")
    }
}
