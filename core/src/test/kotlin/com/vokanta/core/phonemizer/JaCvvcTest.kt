package com.vokanta.core.phonemizer

import org.junit.Test

/** Cases from OpenUtau.Test/Plugins/JaCvvcTest.cs. */
class JaCvvcTest : PhonemizerTestBase() {
    override fun create() = JapaneseCVVCPhonemizer()

    @Test fun sustainAndColor() = run("ja_cvvc", listOf("あ", "+", "あ", "-"), listOf("C4", "C4", "C4", "C4"), listOf("", "", "弱", ""),
        listOf("- あ_C4", "a あ_弱C4", "-"))

    @Test fun vcInsertion() = run("ja_cvvc", listOf("ラ", "リ", "ル", "ら"), listOf("C4", "C4", "C4", "C4"), listOf("", "", "", ""),
        listOf("ラ_C4", "a ly_C4", "リ_C4", "i l_C4", "ル_C4", "u r_C4", "ら_C4"))

    @Test fun unicodeAndPitchSubbanks() = run("ja_cvvc", listOf("が", "が", "ヴ", "ヴ"),
        listOf("A3", "C4", "D4", "E4"), listOf("", "", "", ""),
        listOf("が_A3", "a g_A3", "が_C4", "a v_C4", "ヴ_C4", "u v_C4", "ヴ_F4"))

    @Test fun colorTest() = runParams("ja_cvvc", listOf(
        NP("あ", phonemes = listOf(PP(color = ""), PP(color = "強"))),
        NP("か"),
    ), listOf("- あ_C4", "a k_強B3", "か_C4"))

    @Test fun vcPositionUsesNextPreutter() {
        val p = create()
        p.bindSinger(singer("ja_cvvc"))
        p.setTiming(com.vokanta.core.music.TimeAxis(120.0))
        val a = PNote("か", 60, 0, 480); val b = PNote("さ", 60, 480, 480)
        val r = p.process(listOf(a), null, b, null, b, emptyList())
        org.junit.Assert.assertEquals(2, r.phonemes.size)
        org.junit.Assert.assertTrue(r.phonemes[1].position in 240 until 480)
    }
}
