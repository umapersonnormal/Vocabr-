package com.vokanta.core.phonemizer

/**
 * Japanese CV (単独音) phonemizer.
 *
 * OpenUtau has no dedicated "JA CV" class: CV banks are sung with the Default phonemizer or with the
 * legacy JA VCV phonemizer, which falls back from "v CV" / "* CV" to the plain "CV" alias. This class
 * implements exactly that behaviour for CV banks, made explicit:
 *  - phonetic hint wins;
 *  - first note of a phrase (no adjacent previous note): "- CV", then "CV";
 *  - note following an adjacent note: "CV"; plain vowels/ん after a vowel-ending note try "* V" first
 *    (the vowel-continuation alias many CV banks provide, e.g. Kasane Teto 単独音), as JA CVVC does;
 *  - "+" extender notes sustain the previous phoneme (handled by the runner);
 *  - unknown lyrics are passed through so the editor can flag the missing sample.
 * It never inserts VC/VCV transitions, which CV banks do not record.
 */
class JapaneseCVPhonemizer : Phonemizer() {
    override val id = "ja-cv"
    override val name = "Japanese CV Phonemizer"
    override val tag = "JA CV"
    override val language = "JA"

    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        val note = notes[0]
        if (!note.phoneticHint.isNullOrEmpty()) {
            val hint = nfc(note.phoneticHint)
            checkOtoUntilHit(listOf(hint), note)?.let { return simple(it.alias) }
        }
        val lyric = nfc(note.lyric)
        val tests = if (prevNeighbour == null) {
            listOf("- $lyric", lyric)
        } else {
            var prevLyric = nfc(prevNeighbour.lyric)
            if (!prevNeighbour.phoneticHint.isNullOrEmpty()) prevLyric = nfc(prevNeighbour.phoneticHint)
            val prevVowel = JapaneseVCVPhonemizer.VOWEL_LOOKUP[Kana.toUnicodeElements(prevLyric).lastOrNull() ?: ""]
            if (prevVowel != null && lyric in JapaneseCVVCPhonemizer.PLAIN_VOWELS) listOf("* $lyric", lyric, "- $lyric")
            else listOf(lyric, "- $lyric")
        }
        checkOtoUntilHit(tests, note)?.let { return simple(it.alias) }
        return simple(lyric)
    }
}
