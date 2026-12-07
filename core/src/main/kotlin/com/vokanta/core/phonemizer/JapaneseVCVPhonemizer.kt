package com.vokanta.core.phonemizer

/**
 * Japanese VCV phonemizer. Faithful Kotlin port of
 * OpenUtau.Plugin.Builtin.JapaneseVCVPhonemizer ("JA VCV", MIT, Copyright (c) 2014 StAkira and contributors).
 * Looks up the trailing vowel of the previous neighbouring note and tries "v CV", "* CV", "CV", "- CV".
 * First notes (no adjacent previous note) use "- CV" then "CV".
 */
class JapaneseVCVPhonemizer : Phonemizer() {
    override val id = "ja-vcv"
    override val name = "Japanese VCV Phonemizer"
    override val tag = "JA VCV"
    override val language = "JA"

    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        val note = notes[0]
        val currentLyric = nfc(note.lyric)
        if (!note.phoneticHint.isNullOrEmpty()) {
            checkOtoUntilHit(listOf(nfc(note.phoneticHint)), note)?.let { return simple(it.alias) }
        }
        var tests = listOf("- $currentLyric", currentLyric)
        if (prevNeighbour != null) {
            var prevLyric = nfc(prevNeighbour.lyric)
            if (!prevNeighbour.phoneticHint.isNullOrEmpty()) prevLyric = nfc(prevNeighbour.phoneticHint)
            val unicode = Kana.toUnicodeElements(prevLyric)
            val vow = VOWEL_LOOKUP[unicode.lastOrNull() ?: ""]
            if (vow != null) tests = listOf("$vow $currentLyric", "* $currentLyric", currentLyric, "- $currentLyric")
        }
        checkOtoUntilHit(tests, note)?.let { return simple(it.alias) }
        return simple(currentLyric)
    }

    companion object {
        private val VOWELS = arrayOf(
            "a=ぁ,あ,か,が,さ,ざ,た,だ,な,は,ば,ぱ,ま,ゃ,や,ら,わ,ァ,ア,カ,ガ,サ,ザ,タ,ダ,ナ,ハ,バ,パ,マ,ャ,ヤ,ラ,ワ,a",
            "e=ぇ,え,け,げ,せ,ぜ,て,で,ね,へ,べ,ぺ,め,れ,ゑ,ェ,エ,ケ,ゲ,セ,ゼ,テ,デ,ネ,ヘ,ベ,ペ,メ,レ,ヱ,e",
            "i=ぃ,い,き,ぎ,し,じ,ち,ぢ,に,ひ,び,ぴ,み,り,ゐ,ィ,イ,キ,ギ,シ,ジ,チ,ヂ,ニ,ヒ,ビ,ピ,ミ,リ,ヰ,i",
            "o=ぉ,お,こ,ご,そ,ぞ,と,ど,の,ほ,ぼ,ぽ,も,ょ,よ,ろ,を,ォ,オ,コ,ゴ,ソ,ゾ,ト,ド,ノ,ホ,ボ,ポ,モ,ョ,ヨ,ロ,ヲ,o",
            "n=ん,n",
            "u=ぅ,う,く,ぐ,す,ず,つ,づ,ぬ,ふ,ぶ,ぷ,む,ゅ,ゆ,る,ゥ,ウ,ク,グ,ス,ズ,ツ,ヅ,ヌ,フ,ブ,プ,ム,ュ,ユ,ル,ヴ,u",
            "N=ン,ng",
        )
        val VOWEL_LOOKUP: Map<String, String> = buildMap {
            for (line in VOWELS) {
                val (v, list) = line.split('=')
                for (cv in list.split(',')) put(cv, v)
            }
        }
    }
}
