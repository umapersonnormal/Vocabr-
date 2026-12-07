package com.vokanta.core.phonemizer

import com.vokanta.core.voicebank.Voicebank
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Kotlin port of OpenUtau.Plugin.Builtin.SyllableBasedPhonemizer (MIT, Copyright (c) 2014 StAkira and contributors).
 * Splits words into syllables ([prevV] [cc..] [v]) and an ending ([prevV] [cc..] [tail]); subclasses turn them
 * into aliases; this class positions them (transition lengths from the oto preutterance or a tempo constant),
 * validates aliases (YAML fallbacks, child fallbacks) and maps them with subbanks / alternates.
 * The YAML customization file (e.g. arpasing.yaml) is read from the bundled template (OpenUtau writes the same
 * template to its plugin folder) and from the voicebank folder (which overrides it). YAML version migration and
 * file watching are not ported.
 */
abstract class SyllableBasedPhonemizer : Phonemizer() {

    /** Syllable is [V] [C..] [V]. Kotlin class with copy() where OpenUtau relies on struct value semantics. */
    data class Syllable(
        var prevV: String = "",
        var cc: Array<String> = emptyArray(),
        var v: String = "",
        var position: Int = 0,
        var duration: Int = 0,
        var tone: Int = 0,
        var attr: List<PhonemeAttributes> = emptyList(),
        var vowelTone: Int = 0,
        var vowelAttr: List<PhonemeAttributes> = emptyList(),
        var prevWordConsonantsCount: Int = 0,
        var canAliasBeExtended: Boolean = false,
        var nextV: String? = null,
        var nextCc: Array<String>? = null,
        var prevBasePhoneme: String? = null,
        var nextBasePhoneme: String? = null,
    ) {
        val isStartingV get() = prevV == "" && cc.isEmpty()
        val isVV get() = prevV != "" && cc.isEmpty()
        val isStartingCV get() = prevV == "" && cc.isNotEmpty()
        val isVCV get() = prevV != "" && cc.isNotEmpty()
        val isStartingCVWithOneConsonant get() = prevV == "" && cc.size == 1
        val isVCVWithOneConsonant get() = prevV != "" && cc.size == 1
        val isStartingCVWithMoreThanOneConsonant get() = prevV == "" && cc.size > 1
        val isVCVWithMoreThanOneConsonant get() = prevV != "" && cc.size > 1
        val previousWordCc: Array<String> get() = cc.take(prevWordConsonantsCount).toTypedArray()
        val currentWordCc: Array<String> get() = cc.drop(prevWordConsonantsCount).toTypedArray()
    }

    data class Ending(
        var prevV: String = "",
        var cc: Array<String> = emptyArray(),
        var tail: String = "",
        var position: Int = 0,
        var duration: Int = 0,
        var tone: Int = 0,
        var attr: List<PhonemeAttributes> = emptyList(),
    ) {
        val hasTail get() = tail.isNotEmpty()
        val isEndingV get() = cc.isEmpty()
        val isEndingVC get() = cc.isNotEmpty()
        val isEndingVCWithOneConsonant get() = cc.size == 1
        val isEndingVCWithMoreThanOneConsonant get() = cc.size > 1
    }

    class Replacement(val from: Any?, val to: Any?, val where: String = "inside") {
        val fromList: List<String> get() = when (from) { is String -> listOf(from); is List<*> -> from.map { it?.toString() ?: "null" }; else -> emptyList() }
        val toList: List<String> get() = when (to) { is String -> listOf(to); is List<*> -> to.map { it?.toString() ?: "null" }; else -> emptyList() }
    }

    // ---- configuration (OpenUtau fields) ----
    protected var vowels: Array<String> = emptyArray()
    protected var consonants: Array<String> = emptyArray()
    protected var tails: Array<String> = arrayOf("-", "R")
    protected var affricate: Array<String> = emptyArray()
    protected var fricative: Array<String> = emptyArray()
    protected var aspirate: Array<String> = emptyArray()
    protected var semivowel: Array<String> = emptyArray()
    protected var liquid: Array<String> = emptyArray()
    protected var nasal: Array<String> = emptyArray()
    protected var stop: Array<String> = emptyArray()
    protected var tap: Array<String> = emptyArray()
    protected val dictionaryReplacements = LinkedHashMap<String, String>()
    protected val phonemeOverrides = LinkedHashMap<String, Double>()
    protected val yamlFallbacks = ArrayList<Replacement>()
    protected var consExceptions = ArrayList<String>()
    protected var diphthongTails = LinkedHashMap<String, String>()
    protected val diphthongSplits = LinkedHashMap<String, Array<String>>()
    protected val vowelSustains = LinkedHashMap<String, Pair<String, Double>>()
    protected val mergingReplacements = ArrayList<Replacement>()
    protected val splittingReplacements = ArrayList<Replacement>()
    protected var enableGlides = true
    protected val runtimeGlides = HashSet<String>()

    private var backupVowels: Array<String>? = null
    private var backupConsonants: Array<String>? = null
    private var backupDiphthongTails: Map<String, String>? = null
    private var backupDictionaryReplacements: Map<String, String>? = null
    private var dictionary: IG2p? = null
    private var error = ""

    protected open val yamlFileName: String? = null
    /** Resource name (under /com/vokanta/core/g2p/) of the YAML template used as the global configuration. */
    protected open val yamlTemplateResource: String? = null
    protected open val enablePhonemeTokenization = false
    protected open val noGap = true
    protected val transitionBasicLengthMs = 100.0

    protected abstract fun vowelList(): Array<String>
    protected open fun consonantList(): Array<String> = throw UnsupportedOperationException()
    protected abstract fun processSyllable(syllable: Syllable): List<String?>
    protected abstract fun processEnding(ending: Ending): List<String?>
    protected open fun getAliasesFallback(): Map<String, String>? = null
    protected open fun init() {}
    protected open fun getBaseG2ps(): List<IG2p> = emptyList()
    protected open fun getHardcodedFallback(alias: String, tone: Int, suppressedTokens: Set<String>): String? = null

    protected fun glides(alias: String?) { if (alias != null) runtimeGlides.add(alias) }
    protected open fun isGlide(alias: String): Boolean = runtimeGlides.contains(alias) && enableGlides

    // ---------------- singer / YAML ----------------
    override fun bindSinger(singer: Voicebank) {
        super.bindSinger(singer)
        val fileName = yamlFileName
        if (fileName == null) {
            vowels = backupVowels ?: vowelList(); consonants = backupConsonants ?: consonantList()
            readDictionaryAndInit(); return
        }
        val texts = ArrayList<String>()
        yamlTemplateResource?.let { r -> SyllableBasedPhonemizer::class.java.getResourceAsStream("/com/vokanta/core/g2p/$r")?.use { texts.add(it.readBytes().toString(Charsets.UTF_8)) } }
        val singerFile = File(singer.dir, fileName)
        if (singerFile.isFile) texts.add(singerFile.readText(Charsets.UTF_8))

        val bv = backupVowels ?: vowelList().also { backupVowels = it }
        val bc = backupConsonants ?: consonantList().also { backupConsonants = it }
        val bdr = backupDictionaryReplacements ?: LinkedHashMap(dictionaryReplacements).also { backupDictionaryReplacements = it }
        val bdt = backupDiphthongTails ?: LinkedHashMap(diphthongTails).also { backupDiphthongTails = it }
        vowels = bv; consonants = bc; tails = arrayOf("-")
        fricative = emptyArray(); aspirate = emptyArray(); semivowel = emptyArray(); liquid = emptyArray()
        nasal = emptyArray(); stop = emptyArray(); tap = emptyArray(); affricate = emptyArray()
        dictionaryReplacements.clear(); dictionaryReplacements.putAll(bdr)
        diphthongTails = LinkedHashMap(bdt)
        mergingReplacements.clear(); splittingReplacements.clear(); yamlFallbacks.clear(); phonemeOverrides.clear(); vowelSustains.clear()

        for (text in texts) {
            try {
                val data = Yaml(LoaderOptions()).load<Any?>(text) as? Map<*, *> ?: continue
                val symbols = (data["symbols"] as? List<*>)?.mapNotNull { it as? Map<*, *> }
                    ?.mapNotNull { m -> val s = m["symbol"]?.toString(); val t = m["type"]?.toString(); if (s.isNullOrEmpty() || t.isNullOrEmpty()) null else t.lowercase() to s }
                if (!symbols.isNullOrEmpty()) {
                    fun of(type: String) = symbols.filter { it.first == type }.map { it.second }
                    fun merge(y: List<String>, cur: Array<String>) = (y + cur).distinct().toTypedArray()
                    vowels = merge(of("vowel") + of("diphthong"), vowels)
                    tails = merge(of("tail"), tails)
                    val yF = of("fricative"); val yA = of("aspirate"); val yS = of("semivowel"); val yL = of("liquid")
                    val yN = of("nasal"); val ySt = of("stop"); val yT = of("tap"); val yAf = of("affricate")
                    fricative = merge(yF, fricative); aspirate = merge(yA, aspirate); semivowel = merge(yS, semivowel); liquid = merge(yL, liquid)
                    nasal = merge(yN, nasal); stop = merge(ySt, stop); tap = merge(yT, tap); affricate = merge(yAf, affricate)
                    consonants = merge(yF + yA + yS + yL + yN + ySt + yT + yAf, consonants)
                    val diphthongMaps = (data["diphthongs"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
                    for (d in of("diphthong").distinct()) {
                        val custom = diphthongMaps.firstOrNull { it["from"]?.toString() == d }?.get("to")?.toString()
                        diphthongTails[d] = if (!custom.isNullOrEmpty()) custom else "$d-"
                    }
                }
                (data["isglides"] as? Boolean)?.let { enableGlides = it }
                (data["timings"] as? List<*>)?.forEach { t ->
                    val m = t as? Map<*, *> ?: return@forEach
                    val sym = m["symbol"]?.toString() ?: return@forEach
                    (m["value"] as? Number)?.let { phonemeOverrides[sym] = it.toDouble() }
                }
                (data["replacements"] as? List<*>)?.let { reps ->
                    val localMerge = ArrayList<Replacement>(); val localSplit = ArrayList<Replacement>()
                    fun key(o: Any?): String = when (o) { is String -> o; is List<*> -> o.joinToString(",") { it?.toString() ?: "" }; else -> "" }
                    for (r in reps) {
                        val m = r as? Map<*, *> ?: continue
                        val raw = Replacement(m["from"], m["to"], m["where"]?.toString() ?: "inside")
                        val fk = key(raw.from)
                        mergingReplacements.removeAll { key(it.from) == fk }; splittingReplacements.removeAll { key(it.from) == fk }
                        if (raw.from is String) dictionaryReplacements.remove(raw.from)
                        val fl = raw.fromList; val tl = raw.toList
                        val clean = Replacement(if (fl.size == 1) fl[0] else fl, if (tl.size == 1) tl[0] else tl, raw.where)
                        if (clean.from is String) localSplit.add(clean) else localMerge.add(clean)
                    }
                    mergingReplacements.addAll(0, localMerge); splittingReplacements.addAll(0, localSplit)
                }
                (data["fallbacks"] as? List<*>)?.let { fbs ->
                    val local = fbs.mapNotNull { it as? Map<*, *> }.map { Replacement(it["from"], it["to"]) }.filter { it.fromList.isNotEmpty() && it.toList.isNotEmpty() }
                    yamlFallbacks.addAll(0, local)
                }
                (data["diphthongs"] as? List<*>)?.forEach { d ->
                    val m = d as? Map<*, *> ?: return@forEach
                    val f = m["from"]?.toString(); val t = m["to"]?.toString()
                    if (!f.isNullOrEmpty() && !t.isNullOrEmpty()) diphthongTails[f] = t
                }
                (data["vowelsustains"] as? List<*>)?.forEach { v ->
                    val m = v as? Map<*, *> ?: return@forEach
                    val sym = m["symbol"]?.toString(); val sus = m["sustain"]?.toString()
                    if (!sym.isNullOrEmpty() && !sus.isNullOrEmpty()) vowelSustains[sym] = sus to ((m["offset"] as? Number)?.toDouble() ?: 0.0)
                }
            } catch (e: Exception) { /* invalid YAML is ignored, as OpenUtau logs and continues */ }
        }
        readDictionaryAndInit(texts.reversed())
    }

    private fun readDictionaryAndInit(yamlTexts: List<String> = emptyList()) {
        val g2ps = ArrayList<IG2p>()
        for (t in yamlTexts) try { g2ps.add(G2pDictionary.builder().loadYaml(t).build()) } catch (e: Exception) {}
        g2ps.addAll(getBaseG2ps())
        val symbols = HashMap<String, Boolean>()
        for (v in vowelList()) symbols[v] = true
        for (c in (if (consonants.isNotEmpty()) consonants else consonantList())) symbols[c] = false
        dictionary = if (g2ps.isEmpty()) null else G2pRemapper(G2pFallbacks(g2ps), symbols, LinkedHashMap(dictionaryReplacements))
        init()
    }

    // ---------------- main ----------------
    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        error = ""
        if (singerOrNull == null) return simple("")
        val mainNote = notes[0]
        if (mainNote.lyric.startsWith("?")) return simple(mainNote.lyric.substring(1))
        runtimeGlides.clear()
        val nextEnding = if (nextNeighbour != null) makeEnding(listOf(nextNeighbour)) else null
        val syllables = makeSyllables(notes, makeEnding(prevNeighbours), nextEnding) ?: return PhonemizerResult(listOf(Phoneme(error)))

        val predictedBases = arrayOfNulls<String>(syllables.size)
        for (i in syllables.indices) {
            val mod = applyBoundaryReplacements(syllables[i].copy())
            predictedBases[i] = if (mod.v in tails) mod.v else (processSyllable(mod).lastOrNull() ?: mod.v)
        }

        val allSymbols = ArrayList<String?>()
        class Bucket(val symbols: List<String?>, val duration: Int, val position: Int, val isEnding: Boolean, val tone: Int, val vowel: String)
        val buckets = ArrayList<Bucket>()
        var runningPrevBase = ""
        for (i in syllables.indices) {
            val syllable = syllables[i].copy()
            syllable.prevBasePhoneme = runningPrevBase
            syllable.nextBasePhoneme = if (i + 1 < syllables.size) predictedBases[i + 1] else ""
            val isSlur = i < notes.size && isSyllableVowelExtensionNote(notes[i])
            val mod = if (isSlur && syllable.prevV == syllable.v) syllable else applyBoundaryReplacements(syllable.copy())
            if (mod.v in tails) {
                val ending = Ending(mod.prevV, mod.cc, mod.v, mod.position, mod.duration, mod.tone, mod.attr)
                val ep = processEnding(ending)
                if (ep.isNotEmpty()) { buckets.add(Bucket(ep, mod.duration, mod.position, false, mod.tone, "")); allSymbols.addAll(ep) }
                runningPrevBase = mod.v
                continue
            }
            val sp = processSyllable(mod)
            if (sp.isNotEmpty()) {
                buckets.add(Bucket(sp, mod.duration, mod.position, false, mod.tone, mod.v)); allSymbols.addAll(sp)
                runningPrevBase = sp.lastOrNull() ?: ""
            }
        }
        if (nextNeighbour == null) {
            val ending = makeEnding(notes)
            if (ending != null) {
                val me = applyBoundaryReplacements(ending.copy())
                val ep = processEnding(me)
                if (ep.isNotEmpty()) { buckets.add(Bucket(ep, me.duration, me.position, true, ending.tone, "")); allSymbols.addAll(ep) }
            }
        }
        val working = ArrayList(mainNote.attributes)
        syncAttributes(notes, allSymbols, 0, working)

        val phonemes = ArrayList<MPhoneme>()
        var globalIndex = 0
        for (b in buckets) {
            val made = makePhonemes(b.symbols, b.duration, b.position, b.isEnding, b.tone, working, globalIndex).filter { it.phoneme != null }.toMutableList()
            var count = made.size
            if (!b.isEnding && made.isNotEmpty()) {
                val base = made.last()
                val sus = vowelSustains[base.phoneme ?: ""] ?: (if (b.vowel.isNotEmpty()) vowelSustains[b.vowel] else null)
                if (sus != null) {
                    val mapped = validateAlias(sus.first, b.tone)
                    if (hasOto(mapped, b.tone) || hasOto(sus.first, b.tone)) {
                        val off = msToTick(getTransitionBasicLengthMsByConstant() * sus.second)
                        made.add(MPhoneme(sus.first, base.position + off, globalIndex + count)); count++
                    }
                }
            }
            phonemes.addAll(made)
            globalIndex += count
        }
        for (i in phonemes.indices) phonemes[i].index = i
        return PhonemizerResult(assignAllAffixes(phonemes, notes, prevNeighbours, working))
    }

    /** Mutable phoneme used while building the result (OpenUtau Phoneme struct). */
    protected class MPhoneme(var phoneme: String?, var position: Int = 0, var index: Int = 0)

    private fun assignAllAffixes(phonemes: List<MPhoneme>, notes: List<PNote>, prevs: List<PNote>, attrs: List<PhonemeAttributes>): List<Phoneme> {
        var noteIndex = 0
        val out = ArrayList<Phoneme>()
        for ((i, ph) in phonemes.withIndex()) {
            val attr = attrs.firstOrNull { it.index == i }
            val altValue = attr?.alternate ?: parentAlternate()
            val alt = altValue?.toString() ?: ""
            val color = attr?.voiceColor ?: parentVoiceColor()
            val toneShift = attr?.toneShift ?: parentToneShift()
            while (noteIndex < notes.size - 1 && notes[noteIndex].position - notes[0].position < ph.position) noteIndex++
            val noteStart = notes[noteIndex].position - notes[0].position
            val tone = if (ph.position < noteStart) {
                if (noteIndex > 0) notes[noteIndex - 1].tone else if (prevs.isNotEmpty()) prevs.last().tone else notes[noteIndex].tone
            } else notes[noteIndex].tone
            var alias = ph.phoneme ?: continue
            alias = validateAlias(alias, tone + toneShift)
            var mapped = mapPhoneme(alias, tone + toneShift, color, alt, singer)
            if (alt.isNotEmpty() && alt != "0" && mapped == alias) {
                singer.tryGetMappedOto("$alias$alt", tone + toneShift, color)?.let { mapped = it.alias }
            }
            out.add(Phoneme(mapped, ph.position, i))
        }
        return out
    }

    // ---------------- symbols ----------------
    protected open fun tokenizePhonemes(raw: String): List<String> {
        val tokens = ArrayList<String>()
        if (raw.isEmpty()) return tokens
        val known = (vowelList().toList() + (if (consonants.isNotEmpty()) consonants else consonantList()).toList() + tails.toList())
            .filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        var i = 0
        while (i < raw.length) {
            val m = known.firstOrNull { raw.startsWith(it, i) }
            if (m != null) { tokens.add(m); i += m.length } else { tokens.add(raw[i].toString()); i++ }
        }
        return tokens
    }

    protected open fun getSymbols(note: PNote): Array<String>? {
        fun raw(lyrics: String): Array<String> {
            if (lyrics.isEmpty()) return emptyArray()
            if (!enablePhonemeTokenization) return lyrics.split(' ').filter { it.isNotEmpty() }.toTypedArray()
            if (lyrics.contains(" ")) return lyrics.split(' ').filter { it.isNotEmpty() }.flatMap { tokenizePhonemes(it) }.toTypedArray()
            return tokenizePhonemes(lyrics).toTypedArray()
        }
        if (note.lyric in tails) return arrayOf(note.lyric)
        val dict = dictionary ?: return raw(note.lyric)
        if (!note.phoneticHint.isNullOrEmpty()) return raw(note.phoneticHint)
        val result = ArrayList<String>()
        for (sub in note.lyric.trim().split(' ', '_').filter { it.isNotEmpty() }) {
            // OpenUtau queries the exact case first (its packs then fall back to the neural model); keys are lower case.
            val r = dict.query(sub.lowercase()) ?: handleWordNotFound(note) ?: return null
            for (k in r.indices) dictionaryReplacements[r[k]]?.let { r[k] = it }
            result.addAll(r)
        }
        return result.toTypedArray()
    }

    protected open fun handleWordNotFound(note: PNote): Array<String>? {
        val attr = note.attr(0)
        val alt = (attr?.alternate ?: parentAlternate())?.toString() ?: ""
        val color = attr?.voiceColor ?: parentVoiceColor()
        val toneShift = attr?.toneShift ?: parentToneShift()
        val mapped = mapPhoneme(note.lyric, note.tone + toneShift, color, alt, singer)
        error = if (hasOto(mapped, note.tone)) mapped else "word not found"
        return null
    }

    protected fun isSyllableVowelExtensionNote(note: PNote) = note.lyric.startsWith("+~") || note.lyric.startsWith("+*")

    protected open fun replacePhoneme(phoneme: String?, tone: Int = 0): String {
        if (phoneme.isNullOrEmpty()) return ""
        return dictionaryReplacements[phoneme] ?: phoneme
    }

    private class SV(val symbols: Array<String>, val vowelIds: IntArray, val notes: List<PNote>)

    private fun getSymbolsAndVowels(notesIn: List<PNote>): SV? {
        var symbols = getSymbols(notesIn[0]) ?: return null
        if (symbols.isEmpty()) symbols = arrayOf("")
        symbols = applyReplacements(symbols.toList(), false).toTypedArray()
        symbols = applyExtensions(symbols, notesIn)
        val vowelIds = extractVowels(symbols)
        if (vowelIds.isEmpty()) vowelIds.add(symbols.size - 1)
        var notes = notesIn
        if (notes.size < vowelIds.size) notes = handleNotEnoughNotes(notes, vowelIds)
        return SV(symbols, vowelIds.toIntArray(), notes)
    }

    protected open fun handleNotEnoughNotes(notes: List<PNote>, vowelIds: List<Int>): List<PNote> {
        val newNotes = ArrayList(notes.dropLast(1))
        val last = notes.last()
        var position = last.position
        val toSplit = vowelIds.size - newNotes.size
        val duration = last.duration / toSplit / 15 * 15
        for (i in 0 until toSplit) {
            val d = if (i != toSplit - 1) duration else last.duration - duration * (toSplit - 1)
            newNotes.add(PNote("", last.tone, position, d, null, last.attributes))
            position += d
        }
        return newNotes
    }

    protected open fun makeSyllables(inputNotes: List<PNote>, prevEnding: Ending?, nextEnding: Ending?): Array<Syllable>? {
        val sv = getSymbolsAndVowels(inputNotes) ?: return null
        val symbols = sv.symbols; val vowelIds = sv.vowelIds; val notes = sv.notes
        val firstVowelId = vowelIds[0]
        if (notes.size < vowelIds.size) { error = "Not enough extension notes, ${vowelIds.size - notes.size} more expected"; return null }
        val syllables = arrayOfNulls<Syllable>(vowelIds.size)
        syllables[0] = if (prevEnding != null) {
            Syllable(prevEnding.prevV, (prevEnding.cc.toList() + symbols.take(firstVowelId)).toTypedArray(), symbols[firstVowelId], 0,
                prevEnding.duration, prevEnding.tone, prevEnding.attr, notes[0].tone, notes[0].attributes, prevEnding.cc.size)
        } else {
            Syllable("", symbols.take(firstVowelId).toTypedArray(), symbols[firstVowelId], 0, -1, notes[0].tone, notes[0].attributes, notes[0].tone, notes[0].attributes)
        }
        var noteI = 1
        var ccs = ArrayList<String>()
        var position = 0
        var lastSymbolI = firstVowelId + 1
        while (lastSymbolI < symbols.size && noteI < notes.size) {
            if (lastSymbolI !in vowelIds) { ccs.add(symbols[lastSymbolI]); lastSymbolI++; continue }
            position += notes[noteI - 1].duration
            syllables[noteI] = Syllable(syllables[noteI - 1]!!.v, ccs.toTypedArray(), symbols[lastSymbolI], position, notes[noteI - 1].duration,
                notes[noteI - 1].tone, notes[noteI - 1].attributes, notes[noteI].tone, notes[noteI].attributes, canAliasBeExtended = true)
            ccs = ArrayList(); noteI++; lastSymbolI++
        }
        val res = syllables.map { it ?: Syllable() }.toTypedArray()
        for (i in res.indices) {
            when {
                i < res.size - 1 -> { res[i].nextV = res[i + 1].v; res[i].nextCc = res[i + 1].cc }
                nextEnding != null -> { res[i].nextV = nextEnding.prevV; res[i].nextCc = nextEnding.cc }
                else -> { res[i].nextV = ""; res[i].nextCc = emptyArray() }
            }
        }
        return res
    }

    protected fun makeEnding(inputNotes: List<PNote>?): Ending? {
        if (inputNotes == null || inputNotes.isEmpty() || inputNotes[0].lyric.startsWith("?")) return null
        val sv = getSymbolsAndVowels(inputNotes) ?: return null
        val last = sv.vowelIds.last()
        return Ending(sv.symbols[last], sv.symbols.drop(last + 1).toTypedArray(), "", sv.notes.sumOf { it.duration },
            sv.notes.drop(sv.vowelIds.size - 1).sumOf { it.duration }, sv.notes.last().tone, sv.notes.last().attributes)
    }

    private fun applyExtensions(symbols: Array<String>, notes: List<PNote>): Array<String> {
        val out = ArrayList<String>()
        val vowelIds = extractVowels(symbols)
        if (vowelIds.isEmpty()) vowelIds.add(symbols.size - 1)
        var lastVowelI = 0
        out.addAll(symbols.take(vowelIds[lastVowelI] + 1))
        var i = 1
        while (i < notes.size && lastVowelI + 1 < vowelIds.size) {
            if (!isSyllableVowelExtensionNote(notes[i])) {
                val prevVowel = vowelIds[lastVowelI]
                lastVowelI++
                val vowel = vowelIds[lastVowelI]
                out.addAll(symbols.drop(prevVowel + 1).take(vowel - prevVowel))
            } else out.add(symbols[vowelIds[lastVowelI]])
            i++
        }
        out.addAll(symbols.drop(vowelIds[lastVowelI] + 1))
        return out.toTypedArray()
    }

    private fun extractVowels(symbols: Array<String>): ArrayList<Int> {
        val v = vowelList().toHashSet()
        return ArrayList(symbols.indices.filter { symbols[it] in v })
    }

    // ---------------- alias validation ----------------
    protected open fun validateAlias(alias: String, tone: Int = 0): String {
        if (alias.isEmpty()) return alias
        if (singerOrNull == null) return alias
        if (hasOto(alias, tone)) return alias
        val singleRules = yamlFallbacks.filter { it.fromList.size == 1 }.sortedByDescending { it.fromList[0].length }
        val suppressed = HashSet<String>()
        var hasCustomOverride = false
        for (rule in singleRules) {
            val from = rule.fromList[0].trim('(', ')')
            if (!alias.contains(from)) continue
            if (rule.toList.size == 1 && rule.toList[0] == from) suppressed.add(from) else if (rule.toList.isNotEmpty()) hasCustomOverride = true
        }
        for (rule in singleRules) {
            val from = rule.fromList[0].trim('(', ')')
            if (from in suppressed || !alias.contains(from)) continue
            for (target in rule.toList) { val c = alias.replace(from, target); if (hasOto(c, tone)) return c }
        }
        var cascaded = alias
        var changed = false
        for (rule in singleRules) {
            val from = rule.fromList[0].trim('(', ')')
            if (from in suppressed || !cascaded.contains(from)) continue
            for (target in rule.toList) { val c = cascaded.replace(from, target); if (hasOto(c, tone)) return c }
            if (rule.toList.isNotEmpty()) { cascaded = cascaded.replace(from, rule.toList[0]); changed = true }
        }
        if (changed && hasOto(cascaded, tone)) return cascaded
        if (suppressed.isNotEmpty() && !hasCustomOverride && suppressed.any { alias.contains(it) }) return alias
        val child = getHardcodedFallback(alias, tone, suppressed)
        if (!child.isNullOrEmpty() && child != alias && hasOto(child, tone)) return child
        val legacy = getAliasesFallback()?.get(alias)
        if (legacy != null && suppressed.none { alias.contains(it) } && hasOto(legacy, tone)) return legacy
        return if (changed) cascaded else alias
    }

    protected fun hasOto(alias: String?, tone: Int): Boolean {
        val s = singerOrNull ?: return false
        if (alias.isNullOrEmpty()) return false
        return s.tryGetMappedOto(alias, tone, "") != null || s.tryGetOto(alias) != null
    }

    protected fun tryAddPhoneme(source: MutableList<String?>, tone: Int, vararg targets: String?): Boolean {
        for (p in targets) if (p != null && hasOto(p, tone)) { source.add(p); return true }
        return false
    }

    protected fun tryAddPhonemeGlide(source: MutableList<String?>, tone: Int, isGlide: Boolean, vararg targets: String?): Boolean {
        for (p in targets) { if (p == null || !hasOto(p, tone)) continue; source.add(p); if (isGlide) glides(p); return true }
        return false
    }

    protected fun canMakeAliasExtension(s: Syllable) = s.canAliasBeExtended && s.prevV == s.v && s.cc.isEmpty()

    protected fun areTonesFromTheSameSubbank(tone1: Int, tone2: Int): Boolean {
        val subs = singer.subbanks
        if (subs.size == 1) return true
        if (tone1 == tone2) return true
        for (sb in subs) {
            val a = sb.toneSet.contains(tone1); val b = sb.toneSet.contains(tone2)
            if (a && b) return true
            if (a != b) return false
        }
        return true
    }

    // ---------------- timing ----------------
    protected open fun getTransitionBasicLengthMs(alias: String = ""): Double = getTransitionBasicLengthMsByConstant()
    protected fun getTransitionBasicLengthMsByConstant(): Double = transitionBasicLengthMs * getTempoNoteLengthFactor()
    protected open fun getTransitionMultiplier(alias: String): Double = phonemeOverrides[alias] ?: 1.0
    protected open fun getTransitionBasicLengthMs(alias: String, tone: Int, attr: PhonemeAttributes?): Double = getTransitionBasicLengthMs(alias)

    protected fun getTransitionBasicLengthMsByOto(alias: String?, tone: Int = 0, attr: PhonemeAttributes? = null): Double {
        if (alias.isNullOrEmpty()) return getTransitionBasicLengthMsByConstant()
        val color = attr?.voiceColor ?: ""
        val alt = attr?.alternate?.toString() ?: ""
        val toneShift = attr?.toneShift ?: 0
        val validated = validateAlias(alias, tone + toneShift)
        var mapped = mapPhoneme(validated, tone + toneShift, color, alt, singer)
        if (alt.isNotEmpty() && alt != "0" && mapped == validated) singer.tryGetMappedOto("$validated$alt", tone + toneShift, color)?.let { mapped = it.alias }
        val oto = singer.tryGetMappedOto(mapped, tone + toneShift, "") ?: return getTransitionBasicLengthMsByConstant()
        return if (oto.overlap < 0) oto.preutter - oto.overlap else oto.preutter
    }

    protected fun getTempoNoteLengthFactor(): Double = (300 - bpm.coerceIn(90.0, 300.0)) / (300 - 90) / 3 + 0.33

    protected fun isShort(s: Syllable) = s.duration != -1 && tickToMs(s.duration) < getTransitionBasicLengthMs() * 2
    protected fun isShort(e: Ending) = tickToMs(e.duration) < getTransitionBasicLengthMs() * 2

    // ---------------- auto attributes hook ----------------
    protected open fun syncAttributes(notes: List<PNote>, symbols: List<String?>, startIndex: Int, attrs: MutableList<PhonemeAttributes>) {}

    // ---------------- positioning ----------------
    private fun makePhonemes(symbols: List<String?>, containerLength: Int, position: Int, isEnding: Boolean, tone: Int,
                             attrs: List<PhonemeAttributes>, globalStart: Int): List<MPhoneme> {
        val n = symbols.size
        val phonemes = Array(n) { MPhoneme(null) }
        val trueLengths = IntArray(n)
        for (i in 1 until n) {
            val prevI = n - i; val curI = n - i - 1
            val nextAttr = attrs.firstOrNull { it.index == globalStart + prevI }
            val nextAlias = symbols[prevI]; val curAlias = symbols[curI]
            var stretch = nextAttr?.consonantStretchRatio ?: 1.0
            val overrideRatio = if (curAlias != null) getTransitionMultiplier(curAlias) else 1.0
            val base = if (overrideRatio != 1.0) { stretch *= overrideRatio; getTransitionBasicLengthMsByConstant() } else getTransitionBasicLengthMs(nextAlias ?: "", tone, nextAttr)
            trueLengths[i] = msToTick(base * stretch)
        }
        var anchorI = 0
        if (!isEnding && n > 1) { val ci = n - 2; val s = symbols[ci]; if (s != null && isGlide(s)) anchorI = 1 }
        for (i in 0 until n) {
            val pi = n - i - 1
            val gi = globalStart + pi
            val alias = symbols[pi]
            val pAttr = attrs.firstOrNull { it.index == gi }
            if (alias == null) { phonemes[pi] = MPhoneme(null, 0, gi); continue }
            phonemes[pi] = MPhoneme(alias, 0, gi)
            if (i != 0) { phonemes[pi].position = trueLengths[i]; continue }
            if (!isEnding) { var sum = 0; for (k in 1..anchorI) sum += trueLengths[k]; phonemes[pi].position = -sum; continue }
            val stretch = pAttr?.consonantStretchRatio ?: 1.0
            val overrideRatio = getTransitionMultiplier(alias)
            if (overrideRatio != 1.0) { phonemes[pi].position = msToTick(getTransitionBasicLengthMsByConstant() * stretch * overrideRatio); continue }
            val baseMs = getTransitionBasicLengthMsByOto(alias, tone, pAttr)
            phonemes[pi].position = if (noGap) minOf(50, containerLength / 3) else msToTick(baseMs)
        }
        return scalePhonemes(phonemes, position, containerLength)
    }

    private fun scalePhonemes(phonemes: Array<MPhoneme>, startPosition: Int, containerLengthTick: Int): List<MPhoneme> {
        var offset = 0
        var modifier = 1.0
        if (containerLengthTick > 0) {
            val all = phonemes.sumOf { it.position }
            val maxAllowed = (containerLengthTick * 0.8).toInt()
            if (all > maxAllowed) modifier = maxAllowed.toDouble() / all
        }
        for (i in phonemes.indices.reversed()) {
            if (phonemes[i].phoneme == null) continue
            val len = (phonemes[i].position * modifier).toInt()
            phonemes[i].position = startPosition - len - offset
            offset += len
        }
        return phonemes.filter { it.phoneme != null }
    }

    // ---------------- YAML replacements ----------------
    private val groupKeywords = setOf("vowel", "vowels", "consonant", "consonants", "affricate", "fricative", "aspirate", "semivowel", "liquid", "nasal", "stop", "tap")
    protected open fun isGroupKeyword(rule: String): Boolean {
        if (rule.isEmpty()) return false
        return rule.trim('(', ')').split('!', '=', '&')[0].lowercase() in groupKeywords
    }

    protected open fun isGroupMatch(rule: String, actual: String): Boolean {
        if (rule.isEmpty() || actual.isEmpty()) return false
        val clean = rule.trim('(', ')')
        val base = clean.split('!', '=', '&')[0].lowercase()
        if (clean.contains('&')) {
            val added = clean.substring(clean.indexOf('&') + 1).split('!', '=')[0]
            for (inc in added.split(',')) { val t = inc.trim(); if (if (isGroupKeyword(t)) isGroupMatch(t, actual) else t == actual) return true }
        }
        val inBase = when (base) {
            "vowel", "vowels" -> actual in vowelList()
            "consonant", "consonants" -> actual in (if (consonants.isNotEmpty()) consonants else consonantList())
            "affricate" -> actual in affricate; "fricative" -> actual in fricative; "aspirate" -> actual in aspirate
            "semivowel" -> actual in semivowel; "liquid" -> actual in liquid; "nasal" -> actual in nasal
            "stop" -> actual in stop; "tap" -> actual in tap
            else -> false
        }
        if (!inBase) return false
        if (clean.contains('!')) { val ex = clean.substring(clean.indexOf('!') + 1).split('=', '&')[0]; if (ex.split(',').map { it.trim() }.contains(actual)) return false }
        if (clean.contains('=')) { val rs = clean.substring(clean.indexOf('=') + 1).split('!', '&')[0]; if (!rs.split(',').map { it.trim() }.contains(actual)) return false }
        return true
    }

    private fun buildTo(toPh: String, capture: (String) -> String?): String {
        val parts = toPh.split('+')
        val clean = arrayOfNulls<String>(parts.size)
        var baseGroup: String? = null
        for (k in parts.indices) {
            val np = parts[k].trim('(', ')')
            val cut = np.indexOfAny(charArrayOf('!', '=', '&'))
            val pg = if (cut >= 0) np.substring(0, cut) else np
            if (baseGroup == null && isGroupKeyword(pg)) { baseGroup = pg; clean[k] = pg } else clean[k] = np
        }
        val captured = baseGroup?.let { capture(it) } ?: return clean.joinToString("")
        return clean.joinToString("") { if (it == baseGroup) captured else it!! }
    }

    protected open fun applyReplacements(input: List<String>, isBoundary: Boolean): List<String> {
        if (mergingReplacements.isEmpty() && splittingReplacements.isEmpty()) return input
        fun applies(r: Replacement) = r.where == "all" || (!isBoundary && r.where == "inside") || (isBoundary && r.where == "boundary")
        val validRules = (mergingReplacements + splittingReplacements).filter { applies(it) }
            .sortedWith(compareByDescending<Replacement> { it.fromList.size }.thenByDescending { r -> r.fromList.sumOf { it.length } })
        val validSplits = splittingReplacements.filter { applies(it) }.sortedByDescending { r -> r.fromList.sumOf { it.length } }
        val out = ArrayList<String>()
        var idx = 0
        while (idx < input.size) {
            var replaced = false
            for (rule in validRules) {
                val from = rule.fromList
                if (from.isEmpty() || idx + from.size > input.size) continue
                var match = true
                val captures = HashMap<String, MutableList<String>>()
                for (j in from.indices) {
                    val rp = from[j]; val ap = input[idx + j]
                    val baseRp = rp.trim('(', ')').split('!', '=', '&')[0]
                    if (!isGroupKeyword(baseRp) && rp != ap) { match = false; break }
                    if (isGroupKeyword(baseRp)) {
                        if (!isGroupMatch(rp, ap)) { match = false; break }
                        captures.getOrPut(baseRp) { ArrayList() }.add(ap)
                    }
                }
                if (!match) continue
                val to = rule.toList
                if (to.isEmpty()) { idx += from.size; replaced = true; break }
                val capIdx = HashMap<String, Int>()
                for (toPh in to) {
                    out.add(buildTo(toPh) { g ->
                        val list = captures[g]
                        if (list.isNullOrEmpty()) null else {
                            var ci = capIdx[g] ?: 0
                            if (ci >= list.size) ci = list.size - 1
                            capIdx[g] = (capIdx[g] ?: 0) + 1
                            list[ci]
                        }
                    })
                }
                idx += from.size; replaced = true; break
            }
            if (!replaced && validSplits.isNotEmpty()) {
                val cur = input[idx]
                var single = false
                for (rule in validSplits) {
                    val from = rule.fromList
                    if (from.size != 1) continue
                    val rp = from[0]; val baseRp = rp.trim('(', ')').split('!', '=', '&')[0]
                    if (if (isGroupKeyword(baseRp)) !isGroupMatch(rp, cur) else rp != cur) continue
                    val to = rule.toList
                    if (to.isEmpty()) continue
                    for (toPh in to) out.add(buildTo(toPh) { cur })
                    single = true; break
                }
                if (!single) out.add(input[idx])
                idx++
            } else if (!replaced) { out.add(input[idx]); idx++ }
        }
        return out
    }

    private fun applyBoundaryReplacements(s: Syllable): Syllable {
        if (mergingReplacements.isEmpty() && splittingReplacements.isEmpty()) return s
        val hasPrevV = s.prevV.isNotEmpty(); val hasV = s.v.isNotEmpty()
        val cur = ArrayList<String>()
        cur.add(if (hasPrevV) s.prevV else "null"); cur.addAll(s.cc); if (hasV) cur.add(s.v)
        val isBoundary = (hasPrevV && s.position == 0) || !hasPrevV
        val fin = ArrayList(applyReplacements(cur, isBoundary))
        if (fin.isEmpty()) { s.prevV = ""; s.cc = emptyArray(); s.v = ""; return s }
        val first = fin.removeAt(0)
        val newPrevV = if (first == "null") "" else first
        if (!hasV || fin.isEmpty()) { s.prevV = newPrevV; s.cc = fin.toTypedArray(); s.v = ""; return s }
        val vs = vowelList()
        var vIndex = fin.size - 1
        for (i in fin.indices.reversed()) if (fin[i] in vs) { vIndex = i; break }
        s.prevV = newPrevV; s.v = fin[vIndex]; s.cc = fin.take(vIndex).toTypedArray()
        return s
    }

    private fun applyBoundaryReplacements(e: Ending): Ending {
        if (mergingReplacements.isEmpty() && splittingReplacements.isEmpty()) return e
        val cur = ArrayList<String>()
        cur.add(if (e.prevV.isNotEmpty()) e.prevV else "null"); cur.addAll(e.cc); cur.add(if (e.hasTail) e.tail else "null")
        val fin = ArrayList(applyReplacements(cur, true))
        var newPrevV = ""; var newTail = ""
        if (fin.isNotEmpty()) { val f = fin.removeAt(0); newPrevV = if (f == "null") "" else f }
        if (fin.isNotEmpty()) { val l = fin.removeAt(fin.size - 1); newTail = if (l == "null") "" else l }
        e.prevV = newPrevV; e.cc = fin.toTypedArray(); e.tail = newTail
        return e
    }

    /** Symbols of a note as the base class computes them (used by subclasses for look-ahead). */
    protected fun baseSymbols(note: PNote): Array<String>? = getSymbolsBase(note)
    private fun getSymbolsBase(note: PNote): Array<String>? {
        val saved = note
        return getSymbolsNoOverride(saved)
    }
    /** Calls the base implementation of [getSymbols] even when a subclass overrides it. */
    protected fun getSymbolsNoOverride(note: PNote): Array<String>? {
        // replicate SyllableBasedPhonemizer.GetSymbols (base) logic
        fun raw(lyrics: String): Array<String> {
            if (lyrics.isEmpty()) return emptyArray()
            if (!enablePhonemeTokenization) return lyrics.split(' ').filter { it.isNotEmpty() }.toTypedArray()
            if (lyrics.contains(" ")) return lyrics.split(' ').filter { it.isNotEmpty() }.flatMap { tokenizePhonemes(it) }.toTypedArray()
            return tokenizePhonemes(lyrics).toTypedArray()
        }
        if (note.lyric in tails) return arrayOf(note.lyric)
        val dict = dictionary ?: return raw(note.lyric)
        if (!note.phoneticHint.isNullOrEmpty()) return raw(note.phoneticHint)
        val result = ArrayList<String>()
        for (sub in note.lyric.trim().split(' ', '_').filter { it.isNotEmpty() }) {
            val r = dict.query(sub.lowercase()) ?: handleWordNotFound(note) ?: return null
            for (k in r.indices) dictionaryReplacements[r[k]]?.let { r[k] = it }
            result.addAll(r)
        }
        return result.toTypedArray()
    }
}
