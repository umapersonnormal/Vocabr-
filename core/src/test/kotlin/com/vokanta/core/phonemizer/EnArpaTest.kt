package com.vokanta.core.phonemizer

import org.junit.Test

/** Cases from OpenUtau.Test/Plugins/EnArpaTest.cs. */
class EnArpaTest : PhonemizerTestBase() {
    override fun create() = ArpasingPhonemizer()

    @Test fun goodMorning() = run("en_arpa", listOf("good", "morning"), listOf("C4", "C4"), listOf("", ""),
        listOf("- g_3", "g uh_3", "uh d_3", "d m_3", "m ao_3", "ao r_3", "r n_3", "n ih_3", "ih ng_3", "ng -_3"))

    @Test fun goodMorningPitches() = run("en_arpa", listOf("good", "morning", "-"), listOf("A3", "F4", "C4"), listOf("", "", ""),
        listOf("- g_3", "g uh_3", "uh d_3", "d m_3", "m ao", "ao r", "r n", "n ih", "ih ng", "ng -_3"))

    @Test fun color() = runParams("en_arpa", listOf(NP("hi", phonemes = listOf(PP(), PP(color = "Whisper"), PP()))),
        listOf("- hh_3", "hh ay_W", "ay -_3"))

    @Test fun read() = runParams("en_arpa", listOf(NP("read", phonemes = List(4) { PP() })), listOf("- r_3", "r eh_3", "eh d_3", "d -_3"))
    @Test fun hint() = runParams("en_arpa", listOf(NP("read", "r iy d", phonemes = List(4) { PP() })), listOf("- r_3", "r iy_3", "iy d_3", "d -_3"))
    @Test fun hintUnknownWord() = runParams("en_arpa", listOf(NP("asdfjkl", "r iy d", phonemes = List(4) { PP() })), listOf("- r_3", "r iy_3", "iy d_3", "d -_3"))
    @Test fun hintEmptyLyric() = runParams("en_arpa", listOf(NP("", "r iy d", phonemes = List(4) { PP() })), listOf("- r_3", "r iy_3", "iy d_3", "d -_3"))
}
