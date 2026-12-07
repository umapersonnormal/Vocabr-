package com.vokanta.core.phonemizer

import com.vokanta.core.music.MusicMath
import com.vokanta.core.music.TimeAxis
import com.vokanta.core.voicebank.Voicebank
import com.vokanta.core.voicebank.VoicebankLoader
import org.junit.Assert.assertEquals
import java.io.File

/** Mirrors OpenUtau.Test/Plugins/PhonemizerTestBase.cs (fixtures copied from OpenUtau.Test/Files, MIT). */
abstract class PhonemizerTestBase {
    abstract fun create(): Phonemizer

    data class PP(val shift: Int = 0, val alt: Int = 0, val color: String = "")
    data class NP(val lyric: String, val hint: String = "", val tone: String = "C4", val phonemes: List<PP> = listOf(PP()))

    companion object {
        private val cache = HashMap<String, Voicebank>()
        fun singer(name: String): Voicebank = cache.getOrPut(name) {
            val url = PhonemizerTestBase::class.java.getResource("/openutau/$name/character.txt")!!
            VoicebankLoader.load(File(url.toURI()).parentFile, name, checkWav = false)
        }
    }

    fun run(singerName: String, lyrics: List<String>, tones: List<String>, colors: List<String>, expected: List<String>) {
        val groups = ArrayList<MutableList<PNote>>()
        var pos = 240
        for (i in lyrics.indices) {
            if (!lyrics[i].startsWith("+") && groups.isNotEmpty() || groups.isEmpty()) {
                if (!(lyrics[i].startsWith("+") && groups.isNotEmpty())) groups.add(ArrayList())
            }
            groups.last().add(PNote(lyrics[i], MusicMath.nameToTone(tones[i]), pos, 240, null,
                listOf(PhonemeAttributes(0, 1.0, voiceColor = colors[i]))))
            pos += 240
        }
        check(singerName, groups, expected)
    }

    fun runParams(singerName: String, inputs: List<NP>, expected: List<String>) {
        val groups = ArrayList<MutableList<PNote>>()
        var pos = 240
        for (np in inputs) {
            if (!(np.lyric.startsWith("+") && groups.isNotEmpty())) groups.add(ArrayList())
            val attrs = np.phonemes.mapIndexed { j, p -> PhonemeAttributes(j, 1.0, p.shift, if (p.alt == 0) null else p.alt, p.color) }
            groups.last().add(PNote(np.lyric, MusicMath.nameToTone(np.tone), pos, 240, np.hint, attrs))
            pos += 240
        }
        check(singerName, groups, expected)
    }

    private fun check(singerName: String, groups: List<List<PNote>>, expected: List<String>) {
        val p = create()
        p.bindSinger(singer(singerName))
        p.setTiming(TimeAxis(120.0))
        p.setUp(groups)
        val out = ArrayList<String>()
        for (i in groups.indices) {
            val r = p.process(groups[i], groups.getOrNull(i - 1)?.first(), groups.getOrNull(i + 1)?.first(),
                groups.getOrNull(i - 1)?.first(), groups.getOrNull(i + 1)?.first(), groups.getOrNull(i - 1) ?: emptyList())
            out.addAll(r.phonemes.map { it.phoneme })
        }
        assertEquals(expected, out)
    }
}
