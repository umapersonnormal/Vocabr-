package com.vocabr.core.phonemizer

import org.junit.Test

class JaCvTest : PhonemizerTestBase() {
    override fun create() = JapaneseCVPhonemizer()

    @Test fun plainCv() = run("ja_cv", listOf("か", "き", "く"), listOf("C4", "C4", "C4"), listOf("", "", ""), listOf("か", "き", "く"))
    @Test fun sustainedVowel() = run("ja_cv", listOf("あ", "+", "い"), listOf("C4", "C4", "C4"), listOf("", "", ""), listOf("あ", "い"))
    @Test fun missingAlias() = run("ja_cv", listOf("か", "zz"), listOf("C4", "C4"), listOf("", ""), listOf("か", "zz"))
    @Test fun hint() = runParams("ja_cv", listOf(NP("x", hint = "さ")), listOf("さ"))
}
