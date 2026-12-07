package com.vokanta.core.phonemizer

import org.junit.Test

/**
 * Cases from OpenUtau.Test/Plugins/EnArpaPlusTest.cs (fixture en_arpa-plus, MIT). OpenUtau's test harness has no
 * voice part, so the phonemizer sees no surrounding notes for automatic alternates; setUp is neutralised the same way.
 */
class EnArpaPlusTest : PhonemizerTestBase() {
    override fun create(): Phonemizer = object : ArpasingPlusPhonemizer() { override fun setUp(groups: List<List<PNote>>) {} }

    private fun four() = List(4) { PP() }

    @Test fun goodMorningA3() = run("en_arpa-plus", listOf("good", "morning"), listOf("A#3", "A#3"), listOf("", ""),
        listOf("- g_C3", "g uh_C3", "uh d_C3", "d m_C3", "m ao1_C3", "ao r6_C3", "r n_C3", "n ih_C3", "ih ng10_C3", "ng -5_C3"))

    @Test fun goodMorningC3() = run("en_arpa-plus", listOf("good", "morning"), listOf("C3", "C3"), listOf("", ""),
        listOf("- g_C3", "g uh_C3", "uh d_C3", "d m_C3", "m ao1_C3", "ao r6_C3", "r n_C3", "n ih_C3", "ih ng10_C3", "ng -5_C3"))

    @Test fun color() = runParams("en_arpa-plus", listOf(NP("hi", tone = "A#3", phonemes = listOf(PP(), PP(color = "Whisper"), PP()))),
        listOf("- hh_C3", "hh ay_W", "ay -_C3"))

    @Test fun externalEndingRead() = runParams("en_arpa-plus", listOf(NP("read", tone = "C3", phonemes = four())), listOf("- r_C3", "r eh2_C3", "eh d_C3", "d -7_C3"))
    @Test fun externalEndingHint() = runParams("en_arpa-plus", listOf(NP("read", "r iy d", "C3", four())), listOf("- r3_C3", "r iy7_C3", "iy d_C3", "d -_C3"))
    @Test fun externalEndingHintUnknown() = runParams("en_arpa-plus", listOf(NP("asdfjkl", "r iy d", "C3", four())), listOf("- r3_C3", "r iy7_C3", "iy d_C3", "d -_C3"))
    @Test fun externalEndingHintEmpty() = runParams("en_arpa-plus", listOf(NP("", "r iy d", "C3", four())), listOf("- r3_C3", "r iy7_C3", "iy d_C3", "d -_C3"))

    @Test fun ccvMore() = runParams("en_arpa-plus", listOf(NP("more", "m ao r", "C3", four())), listOf("- m_C3", "m ao1_C3", "ao r6_C3", "r -5_C3"))
    @Test fun ccvGlottal() = runParams("en_arpa-plus", listOf(NP("'a", "q ax hh", "C3", four())), listOf("- q_C3", "q ax_C3", "ax hh_C3", "hh -_C3"))

    @Test fun fallbackTrusting() = runParams("en_arpa-plus", listOf(NP("trusting", "", "C3", four())), listOf("- tr_C3", "tr ah2_C3", "ah st_C3", "st ih_C3", "ih ng8_C3", "ng -4_C3"))
    @Test fun fallbackDrive() = runParams("en_arpa-plus", listOf(NP("drive", "", "C3", four())), listOf("- dr3_C3", "dr ay2_C3", "ay v1_C3", "v -1_C3"))

    @Test fun neuralG2pKroidroi() = runParams("en_arpa-plus", listOf(NP("kroidroi", "", "C3", four())), listOf("- kr3_C3", "kr oy_C3", "iy dr_C3", "dr oy_C3", "oy -_C3"))
    @Test fun neuralG2pWhhat() = runParams("en_arpa-plus", listOf(NP("whhat", "", "C3", four())), listOf("- hh_C3", "f w_C3", "w ah1_C3", "ah t1_C3", "t -4_C3"))
}
