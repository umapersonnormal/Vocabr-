package com.vokanta.core.phonemizer

import com.vokanta.core.voicebank.Voicebank

object PhonemizerRegistry {
    class Info(val id: String, val tag: String, val name: String, val language: String?, val factory: () -> Phonemizer)

    val all: List<Info> = listOf(
        Info("ja-cv", "JA CV", "Japanese CV (単独音)", "JA") { JapaneseCVPhonemizer() },
        Info("ja-vcv", "JA VCV", "Japanese VCV (連続音)", "JA") { JapaneseVCVPhonemizer() },
        Info("ja-cvvc", "JA CVVC", "Japanese CVVC", "JA") { JapaneseCVVCPhonemizer() },
        Info("en-arpa", "EN ARPA", "English Arpasing (CMUdict)", "EN") { ArpasingPhonemizer() },
        Info("en-arpa-plus", "EN ARPA+", "English Arpasing+ (Cadlaxa)", "EN") { ArpasingPlusPhonemizer() },
        Info("default", "DEFAULT", "Default (letra = alias)", null) { DefaultPhonemizer() },
    )

    fun byId(id: String?): Info? = all.firstOrNull { it.id == id }
    fun create(id: String?): Phonemizer = (byId(id) ?: all.last()).factory()

    /** Maps OpenUtau class names found in character.yaml "default_phonemizer". */
    fun fromOpenUtauClass(name: String?): Info? {
        if (name == null) return null
        val n = name.substringAfterLast('.')
        return when (n) {
            "JapaneseVCVPhonemizer" -> byId("ja-vcv")
            "JapaneseCVVCPhonemizer" -> byId("ja-cvvc")
            "JapanesePresampPhonemizer" -> null // resolved by analysis
            "ArpasingPhonemizer" -> byId("en-arpa")
            "ArpasingPlusPhonemizer" -> byId("en-arpa-plus")
            "DefaultPhonemizer" -> byId("default")
            else -> null
        }
    }
}

/**
 * Analyses the real alias inventory of a voicebank to suggest a phonemizer.
 * Counts CV kana aliases, VCV aliases ("a か"), VC aliases ("a k") and ARPAbet diphones.
 */
object PhoneticSystemDetector {
    class Report(
        val system: String,
        val phonemizerId: String,
        val confidence: Double,
        val cvCount: Int,
        val vcvCount: Int,
        val vcCount: Int,
        val arpaCount: Int,
        val total: Int,
        val explanation: String,
    )

    private val jaVowels = setOf("a", "i", "u", "e", "o", "n", "N", "-", "*")

    fun analyze(vb: Voicebank): Report {
        var cv = 0; var vcv = 0; var vc = 0; var arpa = 0; var total = 0
        val seen = HashSet<String>()
        for (oto in vb.otos) {
            val a = oto.phonetic
            if (!seen.add(a)) continue
            total++
            val parts = a.split(' ')
            if (parts.size == 2) {
                val (l, r) = parts
                val rKana = Kana.isKana(r)
                when {
                    l in jaVowels && l != "-" && l != "*" && rKana -> vcv++
                    l in jaVowels && r.isNotEmpty() && r.all { it in 'a'..'z' } && r.length <= 3 && !ArpabetG2p.isVowel(r) -> vc++
                    (l == "-" || l == "*") && rKana -> cv++
                    (ArpabetG2p.isValidSymbol(l) || l == "-") && (ArpabetG2p.isValidSymbol(r) || r == "-") -> arpa++
                }
            } else if (parts.size == 1 && Kana.isKana(a)) cv++
        }
        val fromYaml = PhonemizerRegistry.fromOpenUtauClass(vb.defaultPhonemizer)
        return when {
            fromYaml != null -> Report(fromYaml.tag, fromYaml.id, 1.0, cv, vcv, vc, arpa, total, "Definido em character.yaml (default_phonemizer).")
            arpa > maxOf(cv, vcv) && arpa > 10 -> Report("EN ARPA", "en-arpa", arpa.toDouble() / total, cv, vcv, vc, arpa, total, "Aliases em difones ARPAbet.")
            vcv > 30 && vcv >= vc -> Report("JA VCV", "ja-vcv", vcv.toDouble() / total, cv, vcv, vc, arpa, total, "Muitos aliases VCV (\"a か\").")
            vc > 10 && cv > 30 -> Report("JA CVVC", "ja-cvvc", (cv + vc).toDouble() / total, cv, vcv, vc, arpa, total, "Aliases CV com transições VC (\"a k\").")
            cv > 10 -> Report("JA CV", "ja-cv", cv.toDouble() / maxOf(1, total), cv, vcv, vc, arpa, total, "Aliases CV isolados (単独音), sem VC/VCV.")
            else -> Report("Desconhecido", "default", 0.0, cv, vcv, vc, arpa, total, "Sistema não reconhecido; letra usada como alias.")
        }
    }
}
