package com.vokanta.core.phonemizer

import org.junit.Test

class JaCvTest : PhonemizerTestBase() {
    override fun create() = JapaneseCVPhonemizer()

    @Test fun plainCv() = run("ja_cv", listOf("か", "き", "く"), listOf("C4", "C4", "C4"), listOf("", "", ""), listOf("か", "き", "く"))
    @Test fun sustainedVowel() = run("ja_cv", listOf("あ", "+", "い"), listOf("C4", "C4", "C4"), listOf("", "", ""), listOf("あ", "い"))
    @Test fun missingAlias() = run("ja_cv", listOf("か", "zz"), listOf("C4", "C4"), listOf("", ""), listOf("か", "zz"))
    @Test fun hint() = runParams("ja_cv", listOf(NP("x", hint = "さ")), listOf("さ"))

    @Test fun romajiOfYoonAtEndDoesNotCrash() {
        org.junit.Assert.assertEquals("kya", Kana.toRomaji("きゃ"))
        org.junit.Assert.assertEquals("- kya", Kana.toRomaji("- きゃ"))
        org.junit.Assert.assertEquals("shakyo", Kana.toRomaji("しゃきょ"))
        val vb = singer("ja_cvvc")
        org.junit.Assert.assertTrue(vb.suggestions("kya").isNotEmpty())
        vb.suggestions(""); vb.suggestions("a")
    }
}
