package com.vocabr.core.phonemizer

import java.util.zip.GZIPInputStream

/** CMUdict-based ARPAbet dictionary. Port of OpenUtau ArpabetG2p dictionary part (the ONNX OOV predictor is not ported). */
object ArpabetG2p {
    private val symbols: Map<String, String> = mapOf(
        "aa" to "vowel", "ae" to "vowel", "ah" to "vowel", "ao" to "vowel", "aw" to "vowel", "ay" to "vowel",
        "b" to "stop", "ch" to "affricate", "d" to "stop", "dh" to "fricative", "eh" to "vowel", "er" to "vowel",
        "ey" to "vowel", "f" to "fricative", "g" to "stop", "hh" to "aspirate", "ih" to "vowel", "iy" to "vowel",
        "jh" to "affricate", "k" to "stop", "l" to "liquid", "m" to "nasal", "n" to "nasal", "ng" to "nasal",
        "ow" to "vowel", "oy" to "vowel", "p" to "stop", "r" to "liquid", "s" to "fricative", "sh" to "fricative",
        "t" to "stop", "th" to "fricative", "uh" to "vowel", "uw" to "vowel", "v" to "fricative", "w" to "semivowel",
        "y" to "semivowel", "z" to "fricative", "zh" to "fricative",
    )
    @Volatile private var dict: Map<String, Array<String>>? = null

    private fun load(): Map<String, Array<String>> {
        dict?.let { return it }
        synchronized(this) {
            dict?.let { return it }
            val m = HashMap<String, Array<String>>(140000)
            val stream = ArpabetG2p::class.java.getResourceAsStream("/com/vocabr/core/g2p/cmudict-arpabet.txt.gz")
            if (stream != null) {
                GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith(";;;")) continue
                        val parts = line.trim().split("  ")
                        if (parts.size != 2) continue
                        val g = parts[0].lowercase()
                        if (m.containsKey(g)) continue
                        m[g] = parts[1].split(' ').map { it.lowercase().trimEnd('0', '1', '2', '3', '4', '5', '6', '7', '8', '9') }.toTypedArray()
                    }
                }
            }
            dict = m
            return m
        }
    }

    fun isValidSymbol(s: String) = symbols.containsKey(s)
    fun isVowel(s: String) = symbols[s] == "vowel"
    fun isGlide(s: String) = symbols[s] == "semivowel" || symbols[s] == "liquid"
    private val punct = Regex("^\\p{P}$")
    fun query(word: String): Array<String>? {
        if (word.isEmpty() || punct.matches(word)) return null
        return load()[word]?.clone()
    }
}

/**
 * Port of OpenUtau PhonemeBasedPhonemizer + LatinDiphonePhonemizer + ArpasingPhonemizer ("EN ARPA").
 * Words are converted with CMUdict to ARPAbet; aliases are diphones "prev cur" with vowel fallbacks and "- cur".
 * Limitation: words missing from CMUdict are not predicted (OpenUtau uses an ONNX model); use a phonetic hint.
 */
class ArpasingPhonemizer : Phonemizer() {
    override val id = "en-arpa"
    override val name = "English Arpasing Phonemizer"
    override val tag = "EN ARPA"
    override val language = "EN"

    var consonantLength = 60
    var addTail = true
    private val vowelFallback: Map<String, List<String>> =
        "aa=ah,ae;ae=ah,aa;ah=aa,ae;ao=ow;ow=ao;eh=ae;ih=iy;iy=ih;uh=uw;uw=uh;aw=ao".split(';')
            .map { it.split('=') }.associate { it[0] to it[1].split(',') }

    private fun getSymbols(note: PNote): Array<String>? {
        if (note.phoneticHint.isNullOrEmpty()) return ArpabetG2p.query(note.lyric.lowercase())
        return note.phoneticHint.trim().split(Regex("\\s+")).filter { ArpabetG2p.isValidSymbol(it) }.toTypedArray()
    }

    private fun isExtensionNote(n: PNote) = n.lyric.startsWith("+~") || n.lyric.startsWith("+*")

    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        val note = notes[0]
        if (note.lyric.isNotEmpty() && note.lyric[0] == '?') return simple(note.lyric.substring(1))
        val prevSymbols = prevNeighbour?.let { getSymbols(it) }
        if (note.lyric == "-" && prevSymbols != null && prevSymbols.isNotEmpty()) {
            val color = note.attributes.firstOrNull()?.voiceColor ?: parentVoiceColor()
            val alias = "${prevSymbols.last()} -"
            return simple(singer.tryGetMappedOto(alias, note.tone, color)?.alias ?: alias)
        }
        var symbols = getSymbols(note)
        if (addTail && nextNeighbour == null) symbols = (symbols ?: emptyArray()) + "-"
        if (symbols == null || symbols.isEmpty() || (symbols.size == 1 && symbols[0] == "-" && getSymbols(note).isNullOrEmpty())) {
            return simple(note.lyric)
        }
        val isVowel = symbols.map { ArpabetG2p.isVowel(it) }
        val isGlide = symbols.map { ArpabetG2p.isGlide(it) }
        val positions = IntArray(symbols.size)

        data class Align(val index: Int, val tick: Int, val manual: Boolean)
        val alignments = ArrayList<Align>()
        val nonExt = notes.filter { !isExtensionNote(it) }
        for (i in symbols.indices) {
            if (isVowel[i] && alignments.size < nonExt.size) {
                if (i >= 2 && isGlide[i - 1] && !isVowel[i - 2]) alignments.add(Align(i - 1, nonExt[alignments.size].position - notes[0].position, false))
                else alignments.add(Align(i, nonExt[alignments.size].position - notes[0].position, false))
            }
        }
        var position = notes[0].duration
        for (i in 1 until notes.size) {
            notes[i].lyric.substring(1).toIntOrNull()?.let { alignments.add(Align(it - 1, position, true)) }
            position += notes[i].duration
        }
        alignments.add(Align(symbols.size, position, true))
        alignments.sortBy { it.index }
        var i = 0
        while (i < alignments.size) {
            if (alignments[i].manual) {
                while (i > 0 && (alignments[i - 1].tick >= alignments[i].tick || alignments[i - 1].index == alignments[i].index)) { alignments.removeAt(i - 1); i-- }
                while (i < alignments.size - 1 && (alignments[i + 1].tick <= alignments[i].tick || alignments[i + 1].index == alignments[i].index)) alignments.removeAt(i + 1)
            }
            i++
        }
        var startIndex = 0
        val firstVowel = isVowel.indexOf(true)
        var startTick = -consonantLength * firstVowel
        for (a in alignments) {
            distribute(isVowel, positions, startIndex, a.index, startTick, a.tick)
            startIndex = a.index; startTick = a.tick
        }
        val out = ArrayList<Phoneme>()
        var noteIndex = 0
        var prevSymbol = if (prevSymbols == null || prevSymbols.isEmpty()) "-" else prevSymbols.last()
        for (k in symbols.indices) {
            val attr = note.attr(k)
            val alt = (attr?.alternate ?: parentAlternate())?.toString() ?: ""
            val color = attr?.voiceColor ?: parentVoiceColor()
            val toneShift = attr?.toneShift ?: parentToneShift()
            while (noteIndex < notes.size - 1 && notes[noteIndex].position - note.position < positions[k]) noteIndex++
            val tone = if (k == 0 && prevNeighbours.isNotEmpty()) prevNeighbours.last().tone else notes[noteIndex].tone
            out.add(Phoneme(getPhonemeOrFallback(prevSymbol, symbols[k], tone + toneShift, color, alt), positions[k]))
            prevSymbol = symbols[k]
        }
        return PhonemizerResult(out)
    }

    private fun distribute(isVowel: List<Boolean>, pos: IntArray, startIndex: Int, endIndex: Int, startTick: Int, endTick: Int) {
        if (startIndex == endIndex) return
        var consonants = 0; var vowels = 0
        val duration = endTick - startTick
        for (i in startIndex until endIndex) if (isVowel[i]) vowels++ else consonants++
        val consonantDuration = if (vowels > 0) (if (consonants > 0) minOf(consonantLength, duration / 2 / consonants) else 0) else duration / consonants
        val vowelDuration = if (vowels > 0) (duration - consonantDuration * consonants) / vowels else 0
        var p = startTick
        for (i in startIndex until endIndex) {
            pos[i] = p
            p += if (isVowel[i]) vowelDuration else consonantDuration
        }
    }

    private fun getPhonemeOrFallback(prevSymbol: String, symbol: String, tone: Int, color: String, alt: String): String {
        if (alt.isNotEmpty()) singer.tryGetMappedOto("$prevSymbol $symbol$alt", tone, color)?.let { return it.alias }
        singer.tryGetMappedOto("$prevSymbol $symbol", tone, color)?.let { return it.alias }
        vowelFallback[symbol]?.forEach { fb -> singer.tryGetMappedOto("$prevSymbol $fb", tone, color)?.let { return it.alias } }
        singer.tryGetMappedOto("- $symbol", tone, color)?.let { return it.alias }
        return "$prevSymbol $symbol$alt"
    }
}
