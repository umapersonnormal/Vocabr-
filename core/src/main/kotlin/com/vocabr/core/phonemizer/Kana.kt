package com.vocabr.core.phonemizer

import java.text.BreakIterator

/** Romaji <-> kana helpers (original implementation, table-driven, similar in spirit to WanaKana). */
object Kana {
    private val ROMAJI_TO_HIRA: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        val rows = """
            a=あ i=い u=う e=え o=お
            ka=か ki=き ku=く ke=け ko=こ kya=きゃ kyu=きゅ kye=きぇ kyo=きょ
            ga=が gi=ぎ gu=ぐ ge=げ go=ご gya=ぎゃ gyu=ぎゅ gye=ぎぇ gyo=ぎょ
            sa=さ si=すぃ shi=し su=す se=せ so=そ sha=しゃ shu=しゅ she=しぇ sho=しょ sya=しゃ syu=しゅ syo=しょ
            za=ざ zi=ずぃ ji=じ zu=ず ze=ぜ zo=ぞ ja=じゃ ju=じゅ je=じぇ jo=じょ zya=じゃ zyu=じゅ zyo=じょ jya=じゃ jyu=じゅ jyo=じょ
            ta=た ti=てぃ chi=ち tsu=つ tu=とぅ te=て to=と cha=ちゃ chu=ちゅ che=ちぇ cho=ちょ tya=ちゃ tyu=ちゅ tyo=ちょ tsa=つぁ tsi=つぃ tse=つぇ tso=つぉ
            da=だ di=でぃ du=どぅ de=で do=ど dyu=でゅ tyu=てゅ
            na=な ni=に nu=ぬ ne=ね no=の nya=にゃ nyu=にゅ nye=にぇ nyo=にょ
            ha=は hi=ひ fu=ふ hu=ふ he=へ ho=ほ hya=ひゃ hyu=ひゅ hye=ひぇ hyo=ひょ fa=ふぁ fi=ふぃ fe=ふぇ fo=ふぉ
            ba=ば bi=び bu=ぶ be=べ bo=ぼ bya=びゃ byu=びゅ bye=びぇ byo=びょ
            pa=ぱ pi=ぴ pu=ぷ pe=ぺ po=ぽ pya=ぴゃ pyu=ぴゅ pye=ぴぇ pyo=ぴょ
            ma=ま mi=み mu=む me=め mo=も mya=みゃ myu=みゅ mye=みぇ myo=みょ
            ya=や yu=ゆ ye=いぇ yo=よ
            ra=ら ri=り ru=る re=れ ro=ろ rya=りゃ ryu=りゅ rye=りぇ ryo=りょ
            la=ら li=り lu=る le=れ lo=ろ
            wa=わ wi=うぃ we=うぇ wo=を
            va=ヴぁ vi=ヴぃ vu=ヴ ve=ヴぇ vo=ヴぉ
            n=ん nn=ん
        """.trimIndent()
        for (tok in rows.split(Regex("\\s+"))) {
            val kv = tok.split('='); if (kv.size == 2) m[kv[0]] = kv[1]
        }
        m
    }

    private val HIRA_TO_ROMAJI: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for ((k, v) in ROMAJI_TO_HIRA) {
            val prev = m[v]
            if (prev == null || k.length < prev.length) m[v] = k
        }
        m["を"] = "wo"; m["し"] = "shi"; m["ち"] = "chi"; m["つ"] = "tsu"; m["ふ"] = "fu"; m["じ"] = "ji"; m["ん"] = "n"
        m
    }

    fun isRomaji(s: String) = s.isNotEmpty() && s.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }

    /** Converts a single romaji syllable (or sequence) to hiragana. Returns null if not convertible. */
    fun romajiToHiragana(input: String): String? {
        val s = input.lowercase()
        if (!isRomaji(s)) return null
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            // sokuon (double consonant) -> っ
            if (i + 1 < s.length && s[i] == s[i + 1] && s[i] !in "aiueon") { out.append('っ'); i++; continue }
            var matched = false
            for (len in 3 downTo 1) {
                if (i + len > s.length) continue
                val sub = s.substring(i, i + len)
                // "n" followed by a vowel/y must not become ん
                if (sub == "n" && i + 1 < s.length && s[i + 1] in "aiueoy") continue
                val k = ROMAJI_TO_HIRA[sub]
                if (k != null) { out.append(k); i += len; matched = true; break }
            }
            if (!matched) return null
        }
        return out.toString()
    }

    fun katakanaToHiragana(s: String): String = buildString {
        for (c in s) append(if (c in 'ァ'..'ヶ') (c - 0x60) else c)
    }

    fun hiraganaToKatakana(s: String): String = buildString {
        for (c in s) append(if (c in 'ぁ'..'ゖ') (c + 0x60) else c)
    }

    fun isKana(s: String) = s.isNotEmpty() && s.all { it in '぀'..'ヿ' || it == 'ー' }

    /** Best-effort kana -> romaji, used for alias search. Unknown characters are kept. */
    fun toRomaji(s: String): String {
        val h = katakanaToHiragana(s)
        val out = StringBuilder()
        var i = 0
        while (i < h.length) {
            if (i + 1 < h.length) {
                HIRA_TO_ROMAJI[h.substring(i, i + 2)]?.let { out.append(it); i += 2; null } ?: run {
                    out.append(HIRA_TO_ROMAJI[h.substring(i, i + 1)] ?: h.substring(i, i + 1)); i++
                }
            } else { out.append(HIRA_TO_ROMAJI[h.substring(i, i + 1)] ?: h.substring(i, i + 1)); i++ }
        }
        return out.toString().lowercase()
    }

    /** Equivalent of .NET StringInfo text elements (grapheme clusters). */
    fun toUnicodeElements(s: String): List<String> {
        val it = BreakIterator.getCharacterInstance()
        it.setText(s)
        val list = ArrayList<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            list.add(s.substring(start, end)); start = end; end = it.next()
        }
        return list
    }
}
