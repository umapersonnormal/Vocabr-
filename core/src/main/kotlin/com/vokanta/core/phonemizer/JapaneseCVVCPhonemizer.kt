package com.vokanta.core.phonemizer

/**
 * Japanese CVVC phonemizer. Faithful Kotlin port of
 * OpenUtau.Plugin.Builtin.JapaneseCVVCPhonemizer ("JA CVVC", author TUBS; MIT, Copyright (c) 2014 StAkira and contributors).
 * Produces the CV alias of each note and, when the next note is adjacent and starts with a consonant,
 * inserts the "vowel consonant" (VC) alias at the end of the note, with a length derived from the next
 * CV's preutterance/overlap and the consonant stretch ratio (velocity), capped at half the note.
 */
class JapaneseCVVCPhonemizer : Phonemizer() {
    override val id = "ja-cvvc"
    override val name = "Japanese CVVC Phonemizer"
    override val tag = "JA CVVC"
    override val language = "JA"

    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        val note = notes[0]
        var currentLyric = nfc(note.lyric)
        if (!note.phoneticHint.isNullOrEmpty()) currentLyric = nfc(note.phoneticHint)
        val originalCurrentLyric = currentLyric
        val cfLyric = "* $currentLyric"

        if (!note.phoneticHint.isNullOrEmpty()) {
            checkOtoUntilHit(listOf(currentLyric), note)?.let { currentLyric = it.alias }
        } else if (prevNeighbour == null) {
            checkOtoUntilHit(listOf("- $currentLyric", currentLyric), note)?.let { currentLyric = it.alias }
        } else if (currentLyric in PLAIN_VOWELS || currentLyric in NON_VOWELS) {
            var prevLyric = nfc(prevNeighbour.lyric)
            if (!prevNeighbour.phoneticHint.isNullOrEmpty()) prevLyric = nfc(prevNeighbour.phoneticHint)
            val vow = VOWEL_LOOKUP[lastChar(prevLyric)]
            if (vow != null) {
                checkOtoUntilHit(listOf("$vow $currentLyric", cfLyric, currentLyric), note)?.let { currentLyric = it.alias }
            }
        } else {
            checkOtoUntilHit(listOf(cfLyric, currentLyric), note)?.let { currentLyric = it.alias }
        }

        if (nextNeighbour != null && nextNeighbour.phoneticHint.isNullOrEmpty()) {
            val nextLyric = nfc(nextNeighbour.lyric)
            if (nextLyric.length == 1 && nextLyric in PLAIN_VOWELS) return simple(currentLyric)

            val vowel = VOWEL_LOOKUP[lastChar(originalCurrentLyric)] ?: ""
            var consonant = CONSONANT_LOOKUP[firstChar(nextLyric)]
            if (consonant == null && nextLyric.length >= 2) consonant = CONSONANT_LOOKUP[nextLyric.substring(0, 2)]
            if (consonant == null || consonant == "") return simple(currentLyric)

            var vcPhoneme = "$vowel $consonant"
            val vcPhonemes = mutableListOf(vcPhoneme, "")
            SUBSTITUTE_LOOKUP[consonant]?.let { vcPhonemes[1] = "$vowel $it" }
            val oto1 = checkOtoUntilHit(vcPhonemes, note, attrIndex = 1, requireColorMatch = true)
                ?: return simple(currentLyric)
            vcPhoneme = oto1.alias

            val totalDuration = notes.sumOf { it.duration }
            var vcLength = 120
            val nextAttr = nextNeighbour.attr(0)
            val nextOto = singer.tryGetMappedOto(nextLyric, nextNeighbour.tone + (nextAttr?.toneShift ?: parentToneShift()), nextAttr?.voiceColor ?: parentVoiceColor())
            if (nextOto != null) {
                vcLength = if (nextOto.overlap < 0) msToTick(nextOto.preutter - nextOto.overlap) else msToTick(nextOto.preutter)
            }
            vcLength = Math.rint(minOf(totalDuration / 2.0, vcLength * (nextAttr?.consonantStretchRatio ?: parentConsonantStretchRatio()))).toInt()
            return PhonemizerResult(listOf(Phoneme(currentLyric), Phoneme(vcPhoneme, position = totalDuration - vcLength)))
        }
        return simple(currentLyric)
    }

    private fun lastChar(s: String) = if (s.isEmpty()) "\u0000" else s.last().toString()
    private fun firstChar(s: String) = if (s.isEmpty()) "\u0000" else s.first().toString()

    companion object {
        val PLAIN_VOWELS = setOf("あ", "い", "う", "え", "お", "を", "ん", "ン")
        val NON_VOWELS = setOf("息", "吸", "R", "-", "k", "ky", "g", "gy", "s", "sh", "z", "j", "t", "ch", "ty", "ts",
            "d", "dy", "n", "ny", "h", "hy", "f", "b", "by", "p", "py", "m", "my", "y", "r", "4",
            "ry", "w", "v", "ng", "l", "・", "B", "H")
        private val VOWELS = arrayOf(
            "a=ぁ,あ,か,が,さ,ざ,た,だ,な,は,ば,ぱ,ま,ゃ,や,ら,わ,ァ,ア,カ,ガ,サ,ザ,タ,ダ,ナ,ハ,バ,パ,マ,ャ,ヤ,ラ,ワ",
            "e=ぇ,え,け,げ,せ,ぜ,て,で,ね,へ,べ,ぺ,め,れ,ゑ,ェ,エ,ケ,ゲ,セ,ゼ,テ,デ,ネ,ヘ,ベ,ペ,メ,レ,ヱ",
            "i=ぃ,い,き,ぎ,し,じ,ち,ぢ,に,ひ,び,ぴ,み,り,ゐ,ィ,イ,キ,ギ,シ,ジ,チ,ヂ,ニ,ヒ,ビ,ピ,ミ,リ,ヰ",
            "o=ぉ,お,こ,ご,そ,ぞ,と,ど,の,ほ,ぼ,ぽ,も,ょ,よ,ろ,を,ォ,オ,コ,ゴ,ソ,ゾ,ト,ド,ノ,ホ,ボ,ポ,モ,ョ,ヨ,ロ,ヲ",
            "n=ん",
            "u=ぅ,う,く,ぐ,す,ず,つ,づ,ぬ,ふ,ぶ,ぷ,む,ゅ,ゆ,る,ゥ,ウ,ク,グ,ス,ズ,ツ,ヅ,ヌ,フ,ブ,プ,ム,ュ,ユ,ル,ヴ",
            "N=ン",
            "・=・",
        )
        private val CONSONANTS = arrayOf(
            "ch=ち,ちぇ,ちゃ,ちゅ,ちょ", "gy=ぎ,ぎぇ,ぎゃ,ぎゅ,ぎょ", "ts=つ,つぁ,つぃ,つぇ,つぉ", "ty=てぃ,てぇ,てゃ,てゅ,てょ",
            "py=ぴ,ぴぇ,ぴゃ,ぴゅ,ぴょ", "ry=り,りぇ,りゃ,りゅ,りょ", "ly=リ,リェ,リャ,リュ,リョ", "ny=に,にぇ,にゃ,にゅ,にょ",
            "r=ら,る,るぃ,れ,ろ", "hy=ひ,ひぇ,ひゃ,ひゅ,ひょ", "dy=でぃ,でぇ,でゃ,でゅ,でょ", "by=び,びぇ,びゃ,びゅ,びょ",
            "b=ば,ぶ,ぶぃ,べ,ぼ", "d=だ,で,ど,どぃ,どぅ", "g=が,ぐ,ぐぃ,げ,ご", "f=ふ,ふぁ,ふぃ,ふぇ,ふぉ", "h=は,はぃ,へ,ほ,ほぅ",
            "k=か,く,くぃ,け,こ", "j=じ,じぇ,じゃ,じゅ,じょ,ぢ,ぢぇ,ぢゃ,ぢゅ,ぢょ", "m=ま,む,むぃ,め,も", "n=な,ぬ,ぬぃ,ね,の",
            "p=ぱ,ぷ,ぷぃ,ぺ,ぽ", "s=さ,す,すぃ,せ,そ", "sh=し,しぇ,しゃ,しゅ,しょ", "t=た,て,と,とぃ,とぅ",
            "v=ヴ,ヴぁ,ヴぃ,ヴぅ,ヴぇ,ヴぉ", "ky=き,きぇ,きゃ,きゅ,きょ", "w=うぃ,うぅ,うぇ,うぉ,わ,ゐ,ゑ,を,ヰ,ヱ",
            "y=いぃ,いぇ,や,ゆ,よ", "z=ざ,ず,ずぃ,ぜ,ぞ", "dz=づ,づぃ", "my=み,みぇ,みゃ,みゅ,みょ",
            "ng=ガ,ギ,グ,ゲ,ゴ,ギェ,ギャ,ギュ,ギョ,カ゜,キ゜,ク゜,ケ゜,コ゜,キ゜ェ,キ゜ャ,キ゜ュ,キ゜ョ", "l=ラ,ル,レ,ロ",
            "・=・あ,・い,・う,・え,・お,・ん,・を,・ン",
        )
        private val SUBSTITUTION = arrayOf(
            "ty,ch,ts=t", "j,dy=d", "gy=g", "ky=k", "py=p", "ny=n", "ry=r", "my=m", "hy,f=h", "by,v=b", "dz=z", "l=r", "ly=l",
        )
        val VOWEL_LOOKUP: Map<String, String> = buildMap {
            for (line in VOWELS) { val (v, l) = line.split('='); for (cv in l.split(',')) put(cv, v) }
        }
        val CONSONANT_LOOKUP: Map<String, String> = buildMap {
            for (line in CONSONANTS) { val (c, l) = line.split('='); for (cv in l.split(',')) put(cv, c) }
        }
        val SUBSTITUTE_LOOKUP: Map<String, String> = buildMap {
            for (line in SUBSTITUTION) { val (o, r) = line.split('='); for (x in o.split(',')) put(x, r) }
        }
    }
}
