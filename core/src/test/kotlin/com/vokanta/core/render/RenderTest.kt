package com.vokanta.core.render

import com.vokanta.core.audio.SampleBank
import com.vokanta.core.audio.WavIO
import com.vokanta.core.phonemizer.JapaneseCVPhonemizer
import com.vokanta.core.project.Project
import com.vokanta.core.testutil.AudioChecks
import com.vokanta.core.testutil.SyntheticVoicebank
import com.vokanta.core.voicebank.VoicebankLoader
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RenderTest {
    companion object {
        lateinit var bankDir: File
        @BeforeClass @JvmStatic fun setup() {
            bankDir = SyntheticVoicebank.create(Files.createTempDirectory("vb").toFile(), "cv", 220.0).dir
        }
    }

    private fun engine() = RenderEngine(SampleBank())

    private fun project(vararg notes: Triple<Int, Int, String>): Project {
        val p = Project(); p.bpm = 120.0
        var pos = 0
        for ((tone, dur, lyric) in notes) { p.addNote(p.tracks[0], pos, dur, tone, lyric); pos += dur }
        return p
    }

    @Test fun singleNoteRendersAtTargetPitch() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(69, 960, "あ"))  // A4 = 440 Hz (source is A3 220 Hz)
        val plan = RenderPlanner.plan(p, vb, JapaneseCVPhonemizer())
        assertEquals(listOf("- あ"), plan.phonemes.map { it.phoneme })
        val r = engine().render(plan)
        assertTrue(AudioChecks.allFinite(r.samples))
        assertTrue(r.samples.size > 44100 * 0.9)
        val tone = AudioChecks.medianTone(r.samples, 8000, 30000)
        assertEquals(69.0, tone, 0.35)
    }

    @Test fun pitchChangeBetweenNotes() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(57, 960, "あ"), Triple(64, 960, "あ"))
        val r = engine().render(RenderPlanner.plan(p, vb, JapaneseCVPhonemizer()))
        val sr = 44100; val noteLen = sr // 960 ticks at 120bpm = 1 s
        val off = (-r.startMs * 44.1).toInt()
        assertEquals(57.0, AudioChecks.medianTone(r.samples, off + 8000, off + noteLen - 8000), 0.35)
        assertEquals(64.0, AudioChecks.medianTone(r.samples, off + noteLen + 8000, off + 2 * noteLen - 8000), 0.35)
    }

    @Test fun multipleNotesAreContinuous() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(60, 480, "か"), Triple(62, 480, "な"), Triple(64, 480, "ら"), Triple(65, 480, "さ"), Triple(67, 480, "あ"))
        val plan = RenderPlanner.plan(p, vb, JapaneseCVPhonemizer())
        assertEquals(1, plan.phrases.size)
        assertTrue(plan.missing.isEmpty())
        val r = engine().render(plan)
        val off = (-r.startMs * 44.1).toInt()
        // no silent holes inside the phrase (10 ms windows)
        val win = 441
        var minRms = Double.MAX_VALUE
        var i = off + 2000
        while (i + win < off + (5 * 0.5 * 44100).toInt() - 4000) { minRms = minOf(minRms, AudioChecks.rms(r.samples, i, i + win)); i += win }
        assertTrue("phrase has a gap (min rms $minRms)", minRms > 0.003)
        assertTrue(AudioChecks.peak(r.samples) < 1.5f)
    }

    @Test fun cacheReusesUnchangedPhrases() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(60, 480, "か"), Triple(62, 480, "な"))
        p.addNote(p.tracks[0], 1920, 480, 64, "ら")
        val e = engine()
        val r1 = e.render(RenderPlanner.plan(p, vb, JapaneseCVPhonemizer()))
        assertEquals(2, r1.phrasesRendered)
        p.tracks[0].notes.last().tone = 65
        val r2 = e.render(RenderPlanner.plan(p, vb, JapaneseCVPhonemizer()))
        assertEquals(1, r2.phrasesFromCache)
        assertEquals(1, r2.phrasesRendered)
    }

    @Test fun missingAliasIsReportedNotRendered() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(60, 480, "か"), Triple(60, 480, "ぴゃ"))
        val plan = RenderPlanner.plan(p, vb, JapaneseCVPhonemizer())
        assertEquals(1, plan.missing.size)
        val r = engine().render(plan)
        assertEquals(1, r.errors.size)
        assertTrue(r.samples.isNotEmpty())
    }

    @Test fun cancellation() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(60, 480, "か"), Triple(62, 480, "な"))
        val tok = com.vokanta.core.audio.CancellationToken(); tok.cancel()
        try { engine().render(RenderPlanner.plan(p, vb, JapaneseCVPhonemizer()), tok); fail() } catch (e: java.util.concurrent.CancellationException) {}
    }

    @Test fun endToEndWavExport() {
        val vb = VoicebankLoader.load(bankDir)
        val p = project(Triple(60, 480, "ら"), Triple(62, 480, "ら"), Triple(64, 960, "ら"))
        p.tracks[0].notes.last().vibrato.length = 70.0
        val r = engine().render(RenderPlanner.plan(p, vb, JapaneseCVPhonemizer()))
        for ((sr, bits) in listOf(44100 to 16, 48000 to 24)) {
            val f = File.createTempFile("e2e", ".wav")
            val data = if (sr == 44100) r.samples else com.vokanta.core.audio.Resample.convert(r.samples, 44100, sr)
            WavIO.write(f, data, sr, bits)
            assertTrue(f.isFile && f.length() > 44)
            val back = WavIO.read(f)
            assertEquals(sr, back.sampleRate); assertEquals(bits, back.bitsPerSample)
            val dur = back.samples.size.toDouble() / sr
            assertTrue("duration $dur", dur in 1.8..2.6)
            assertTrue(AudioChecks.rms(back.samples) > 0.01)
            assertTrue(AudioChecks.allFinite(back.samples))
            f.delete()
        }
    }
}
