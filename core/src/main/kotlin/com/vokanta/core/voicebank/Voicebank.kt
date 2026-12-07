package com.vokanta.core.voicebank

import com.vokanta.core.music.MusicMath
import java.io.File
import java.nio.charset.Charset

/**
 * One oto.ini entry. Layout (from OpenUtau.Classic.Oto):
 * ```
 * |-offset-|-consonant-(fixed)-|-stretched-|-cutoff-|
 * |        |-preutter-----|
 * |        |-overlap-|
 * ```
 * All values are milliseconds. A negative cutoff means "length of consonant+stretched part measured from offset".
 */
data class Oto(
    val alias: String,
    val wav: String,
    val offset: Double,
    val consonant: Double,
    val cutoff: Double,
    val preutter: Double,
    val overlap: Double,
    val isValid: Boolean = true,
    val error: String = "",
    /** Subdirectory name relative to the voicebank root ("" for root). */
    val set: String = "",
    /** Absolute path of the wav file. */
    val file: String = "",
    /** Alias with subbank prefix/suffix removed. */
    var phonetic: String = alias,
    var subbanks: List<Subbank> = emptyList(),
    val line: Int = -1,
) {
    fun isColorMatch(color: String?): Boolean = subbanks.any { it.color == (color ?: "") }
    val color: String get() = subbanks.joinToString(", ") { if (it.color.isBlank()) "(main)" else it.color }
}

data class Subbank(
    val color: String = "",
    val prefix: String = "",
    val suffix: String = "",
    val toneRanges: List<String> = emptyList(),
) {
    val toneSet: Set<Int> by lazy {
        val s = HashSet<Int>()
        for (r in toneRanges) MusicMath.parseToneRange(r)?.let { range -> for (i in range) s.add(i) }
        s
    }
}

class OtoSet(val file: String, val name: String, val otos: MutableList<Oto> = ArrayList())

/**
 * A loaded UTAU (classic) voicebank. Mirrors OpenUtau's Voicebank + ClassicSinger lookup semantics.
 */
class Voicebank(
    val id: String,
    val dir: File,
) {
    var name: String = ""
    var image: String? = null
    var portrait: String? = null
    var author: String? = null
    var voice: String? = null
    var web: String? = null
    var version: String? = null
    var sample: String? = null
    var otherInfo: String = ""
    /** Author's readme / terms-of-use files found in the voicebank folder (file name to text), shown to the user. */
    var termsFiles: List<Pair<String, String>> = emptyList()
    var defaultPhonemizer: String? = null
    var singerType: String = "utau"
    var textFileEncoding: Charset = com.vokanta.core.util.TextDecoding.SHIFT_JIS
    var useFilenameAsAlias: Boolean? = null
    val otoSets = ArrayList<OtoSet>()
    val subbanks = ArrayList<Subbank>()
    val errors = ArrayList<String>()
    val warnings = ArrayList<String>()
    val unknownFiles = ArrayList<String>()
    var language: String? = null

    /** Ordered so that longer prefix+suffix match first (as ClassicSinger). */
    private var sortedSubbanks: List<Subbank> = emptyList()
    private val otoMap = LinkedHashMap<String, Oto>()
    private val allOtos = ArrayList<Oto>()

    val otos: List<Oto> get() = allOtos
    val aliases: Set<String> get() = otoMap.keys

    /** Builds alias maps; called by the loader after parsing. Port of ClassicSinger.Load(). */
    fun index() {
        otoMap.clear(); allOtos.clear()
        sortedSubbanks = subbanks.sortedByDescending { it.prefix.length + it.suffix.length }
        val groups = sortedSubbanks.groupBy { Pair(it.prefix, it.suffix) }.entries.toList()
        val dummy = listOf(Subbank())
        for (set in otoSets) {
            for (oto in set.otos) {
                if (!oto.isValid) {
                    if (oto.error.isNotEmpty()) errors.add(oto.error)
                    continue
                }
                var matched = false
                for ((key, banks) in groups) {
                    val (p, s) = key
                    val a = oto.alias
                    if (a.length >= p.length + s.length && a.startsWith(p) && a.endsWith(s)) {
                        oto.phonetic = a.substring(p.length, a.length - s.length)
                        oto.subbanks = banks
                        matched = true
                        break
                    }
                }
                if (!matched) oto.subbanks = dummy
                allOtos.add(oto)
                if (!otoMap.containsKey(oto.alias)) otoMap[oto.alias] = oto
            }
        }
    }

    val colors: List<String> get() = subbanks.map { it.color }.distinct().sorted()

    fun tryGetOto(alias: String): Oto? = otoMap[alias]

    /** Port of ClassicSinger.TryGetMappedOto(phoneme, tone, color). */
    fun tryGetMappedOto(phoneme: String, tone: Int, color: String? = ""): Oto? {
        val c = color ?: ""
        val sb = sortedSubbanks.firstOrNull { it.color == c && it.toneSet.contains(tone) }
        if (sb != null) otoMap[sb.prefix + phoneme + sb.suffix]?.let { return it }
        val main = sortedSubbanks.firstOrNull { it.color.isEmpty() && it.toneSet.contains(tone) }
        if (main != null) otoMap[main.prefix + phoneme + main.suffix]?.let { return it }
        return otoMap[phoneme]
    }

    /** Alias suggestions for the phoneme editor (search by alias or phonetic). */
    fun suggestions(text: String?, limit: Int = 200): List<String> {
        val t = text?.lowercase()?.replace(" ", "") ?: ""
        val out = LinkedHashSet<String>()
        for (oto in otoMap.values) {
            if (t.isEmpty() || oto.alias.lowercase().replace(" ", "").contains(t) ||
                com.vokanta.core.phonemizer.Kana.toRomaji(oto.alias).replace(" ", "").contains(t)) {
                out.add(oto.phonetic)
                if (out.size >= limit) break
            }
        }
        return out.toList().sortedWith(compareBy({ it.length }, { it }))
    }

    fun avatarFile(): File? = image?.let { File(dir, it) }?.takeIf { it.isFile }
    fun portraitFile(): File? = portrait?.let { File(dir, it) }?.takeIf { it.isFile }

    override fun toString() = name
}
