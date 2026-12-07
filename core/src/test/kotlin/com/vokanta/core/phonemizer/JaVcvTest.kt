package com.vokanta.core.phonemizer

import org.junit.Test

/** Cases from OpenUtau.Test/Plugins/JaVcvTest.cs plus extra context cases. */
class JaVcvTest : PhonemizerTestBase() {
    override fun create() = JapaneseVCVPhonemizer()

    @Test fun sustainAndColor() = run("ja_vcv", listOf("あ", "+", "あ", "-"), listOf("C4", "C4", "C4", "C4"), listOf("", "", "Clear", ""),
        listOf("- あA3", "a あCA3", "-"))

    @Test fun vowelContextAndSubbanks() = run("ja_vcv", listOf("お", "にょ", "ひょ", "みょ", "びょ", "ぴょ", "りょ"),
        listOf("A3", "C4", "D4", "E4", "F4", "G3", "F3"), listOf("", "Clear", "", "", "Whisper", "", ""),
        listOf("- おA3", "o にょCA3", "o ひょD4", "o みょD4", "o びょWD4", "o ぴょA3", "o りょA3"))

    @Test fun explicitAliases() = run("ja_vcv", listOf("- ず", "u と", "o R"), listOf("A3", "C4", "D4"), listOf("", "", ""),
        listOf("- ずA3", "u とA3", "o RD4"))

    @Test fun unicodeNormalization() = run("ja_vcv", listOf("が", "が", "ヴ", "ヴ"),
        listOf("A3", "C4", "D4", "E4"), listOf("", "", "", ""), listOf("- がA3", "a がA3", "a ヴD4", "u ヴD4"))

    @Test fun firstNoteAndVowelChanges() = run("ja_vcv", listOf("か", "き", "く", "け", "こ"), listOf("C4", "C4", "C4", "C4", "C4"),
        listOf("", "", "", "", ""), listOf("- かA3", "a きA3", "i くA3", "u けA3", "e こA3"))

    @Test fun repeatedSyllables() = run("ja_vcv", listOf("ら", "ら", "ら"), listOf("C4", "C4", "C4"), listOf("", "", ""),
        listOf("- らA3", "a らA3", "a らA3"))

    @Test fun missingAliasPassesLyricThrough() = run("ja_vcv", listOf("ん", "xyz"), listOf("C4", "C4"), listOf("", ""),
        listOf("- んA3", "xyz"))
}
