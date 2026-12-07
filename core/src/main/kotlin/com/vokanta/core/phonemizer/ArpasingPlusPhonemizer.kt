package com.vokanta.core.phonemizer

import com.vokanta.core.voicebank.Oto
import com.vokanta.core.voicebank.Voicebank
import java.io.File

/**
 * Kotlin port of OpenUtau.Plugin.Builtin.ArpasingPlusPhonemizer ("EN ARPA+", author Cadlaxa; MIT,
 * Copyright (c) 2014 StAkira and contributors). Custom ARPAsing phonemizer whose focus is falling back to the
 * aliases that exist in each ARPAsing bank: CMUdict-derived ARPAbet+ dictionary (+ neural G2P for unknown words),
 * syllable/ending construction with VV, CV, CCV, VC, VCV and ending clusters, alias format variants
 * ("- CV", "C V", "C_V", ...), vowel/consonant/contextual fallbacks, YAML customization (arpasing.yaml) and
 * automatic alternate selection by recording (wav file name) continuity.
 * The original code is reproduced literally, including its quirks (e.g. string interpolation of arrays).
 */
open class ArpasingPlusPhonemizer : SyllableBasedPhonemizer() {
    override val id = "en-arpa-plus"
    override val name = "Arpasing+ Phonemizer"
    override val tag = "EN ARPA+"
    override val language = "EN"
    override val yamlFileName = "arpasing.yaml"
    override val yamlTemplateResource = "arpasing.template.yaml"
    override val enablePhonemeTokenization = true

    init {
        vowels = arrayOf(
            "aa", "ax", "ae", "ah", "ao", "aw", "ay", "eh", "er", "ey", "ih", "iy", "ow", "oy", "uh", "uw", "a", "e", "i", "o", "u", "ai", "ei", "oi", "au", "ou", "ix", "ux",
            "aar", "ar", "axr", "aer", "ahr", "aor", "or", "awr", "aur", "ayr", "air", "ehr", "eyr", "eir", "ihr", "iyr", "ir", "owr", "our", "oyr", "oir", "uhr", "uwr", "ur",
            "aal", "al", "axl", "ael", "ahl", "aol", "ol", "awl", "aul", "ayl", "ail", "ehl", "el", "eyl", "eil", "ihl", "iyl", "il", "owl", "oul", "oyl", "oil", "uhl", "uwl", "ul",
            "aan", "an", "axn", "aen", "ahn", "aon", "on", "awn", "aun", "ayn", "ain", "ehn", "en", "eyn", "ein", "ihn", "iyn", "in", "own", "oun", "oyn", "oin", "uhn", "uwn", "un",
            "aang", "ang", "axng", "aeng", "ahng", "aong", "ong", "awng", "aung", "ayng", "aing", "ehng", "eng", "eyng", "eing", "ihng", "iyng", "ing", "owng", "oung", "oyng", "oing", "uhng", "uwng", "ung",
            "aam", "am", "axm", "aem", "ahm", "aom", "om", "awm", "aum", "aym", "aim", "ehm", "em", "eym", "eim", "ihm", "iym", "im", "owm", "oum", "oym", "oim", "uhm", "uwm", "um", "oh",
            "eu", "oe", "yw", "yx", "wx", "ox", "ex", "ea", "ia", "oa", "ua", "ean", "eam", "eang",
        )
        consonants = "b,ch,d,dh,dr,dx,f,g,hh,jh,k,l,m,n,ng,p,q,r,s,sh,t,th,tr,v,w,y,z".split(',').toTypedArray()
        diphthongTails = linkedMapOf("ay" to "y", "ey" to "y", "oy" to "y", "aw" to "w", "ow" to "w", "er" to "r", "iy" to "y")
    }

    override fun vowelList() = vowels
    override fun consonantList() = consonants

    private fun pairs(s: String) = s.split(',').map { it.split('=') }.filter { it.size == 2 && it[0] != it[1] }.associate { it[0] to it[1] }
    private val missingVphonemes = pairs("ax=ah,aa=ah,ae=ah,iy=ih,uh=uw,ix=ih,ux=uh,oh=ao,eu=uh,oe=ax,uy=uw,yw=uw,yx=iy,wx=uw,ea=eh,ia=iy,oa=ao,ua=uw,R=-,N=n,mm=m,ll=l")
    private val missingCphonemes = pairs("nx=n,tx=t,dx=d,zh=sh,z=s,ng=n,cl=q,vf=q,dd=d,lx=l")
    private var phoneticHint = false
    private val romajiException = setOf("a", "e", "i", "o", "u")
    /** C# string interpolation of a string[] prints its type name; reproduced so the dr/tr split behaves identically. */
    private val vowelsInterpolated = "System.String[]"

    override fun getSymbols(note: PNote): Array<String>? {
        val original = super.getSymbols(note)
        phoneticHint = !note.phoneticHint.isNullOrEmpty()
        if (original == null) return null
        val out = ArrayList<String>()
        for (s in original) {
            when {
                s == "dr" && !hasOto("$s $vowelsInterpolated", note.tone) && !hasOto("ay $s", note.tone) -> { out.add("d"); out.add(s[1].toString()) }
                s == "tr" && !hasOto("$s $vowelsInterpolated", note.tone) && !hasOto("ay $s", note.tone) -> { out.add("t"); out.add(s[1].toString()) }
                else -> out.add(s)
            }
        }
        return out.toTypedArray()
    }

    override fun getBaseG2ps(): List<IG2p> = listOf(ArpabetPlusG2p)

    override fun bindSinger(singer: Voicebank) {
        super.bindSinger(singer)
        consExceptions = ArrayList((stop.toList() + tap.toList()).distinct())
    }

    // ---------------- AUTO ALTS ----------------
    private class UNote(val position: Int, val duration: Int, val lyric: String, val tone: Int)
    private var unotes: List<UNote> = emptyList()

    override fun setUp(groups: List<List<PNote>>) {
        unotes = groups.flatten().map { UNote(it.position, it.duration, it.lyric, it.tone) }.sortedBy { it.position }
    }

    private fun uNoteAt(absPos: Int): Pair<UNote?, UNote?> {
        if (unotes.isEmpty()) return null to null
        val un = unotes.lastOrNull { it.position <= absPos } ?: unotes[0]
        val idx = unotes.indexOf(un)
        return un to unotes.getOrNull(idx + 1)
    }

    private fun getPureAlias(rawAlias: String?, singer: Voicebank): String {
        if (rawAlias.isNullOrBlank()) return rawAlias ?: ""
        var clean: String = rawAlias
        for (suffix in singer.subbanks.map { it.suffix }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }) {
            if (clean.endsWith(suffix)) { clean = clean.substring(0, clean.length - suffix.length); break }
        }
        for (prefix in singer.subbanks.map { it.prefix }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }) {
            if (clean.startsWith(prefix)) { clean = clean.substring(prefix.length); break }
        }
        clean = clean.replace(Regex("\\s*\\d+$"), "")
        return clean.trim()
    }

    private fun tryGetMappedOtoAnyFormat(singer: Voicebank, baseAlias: String, alt: Int, tone: Int, color: String): Oto? =
        singer.tryGetMappedOto(if (alt == 0) baseAlias else "$baseAlias$alt", tone, color)

    private fun formatForChunking(clean: String): String {
        if (clean.isEmpty()) return ""
        var pure = clean.lowercase().replace("-", "").trim().replace(" ", "_")
        while (pure.contains("__")) pure = pure.replace("__", "_")
        return pure
    }

    private fun mergeChunks(left: String, right: String): String {
        if (left.isEmpty()) return right
        if (right.isEmpty()) return left
        val l = left.split('_'); val r = right.split('_')
        if (l.isNotEmpty() && r.isNotEmpty() && l.last() == r.first()) return left + "_" + r.drop(1).joinToString("_")
        return left + "_" + right
    }

    private class AltCandidate(val alt: Int, val oto: Oto?, val wavNorm: String, val paddedWav: String?, val isPhonetic: Boolean)

    private fun normWav(file: String): String {
        var norm = File(file).name.substringBeforeLast('.').lowercase().replace("-", "").trim().replace(" ", "_")
        while (norm.contains("__")) norm = norm.replace("__", "_")
        return norm
    }

    private fun candidateOf(alt: Int, oto: Oto): AltCandidate { val n = normWav(oto.file); return AltCandidate(alt, oto, n, "_${n}_", n.any { it.isLetter() }) }

    private fun getCandidates(cleanAlias: String, singer: Voicebank, tone: Int, color: String): List<AltCandidate> {
        val list = ArrayList<AltCandidate>()
        val base = cleanAlias.lowercase()
        for (alt in 0 until 25) {
            val oto = tryGetMappedOtoAnyFormat(singer, base, alt, tone, color) ?: continue
            if (oto.file.isEmpty()) continue
            list.add(candidateOf(alt, oto))
        }
        if (list.isEmpty()) tryGetMappedOtoAnyFormat(singer, base, 0, tone, color)?.let { list.add(AltCandidate(0, it, "", "", false)) }
        if (list.isEmpty()) list.add(AltCandidate(0, null, "", "", false))
        return list
    }

    private fun scoreTransition(curr: AltCandidate?, prev: AltCandidate?, currChunk: String, prevChunk: String): Int {
        if (curr == null) return 0
        var score = 0
        if (!curr.paddedWav.isNullOrEmpty() && currChunk.isNotEmpty() && curr.paddedWav.contains("_${currChunk}_")) score += 30
        if (prev != null && !prev.oto?.file.isNullOrEmpty() && !curr.oto?.file.isNullOrEmpty() && curr.oto!!.file.equals(prev.oto!!.file, ignoreCase = true)) {
            score += if (curr.isPhonetic) 150 else 250
        }
        if (prevChunk.isNotEmpty() && currChunk.isNotEmpty()) {
            val back = mergeChunks(prevChunk, currChunk)
            if (back.isNotEmpty()) {
                if (curr.paddedWav != null && curr.paddedWav.contains("_${back}_")) score += 180
                if (prev?.paddedWav != null && prev.paddedWav.contains("_${back}_")) score += 180
            }
        }
        if (prevChunk.isNotEmpty() && curr.paddedWav != null && curr.paddedWav.contains("_${prevChunk}_")) score += 40
        if (currChunk.isNotEmpty() && prev?.paddedWav != null && prev.paddedWav.contains("_${currChunk}_")) score += 40
        return score
    }

    private var runningOto: Oto? = null

    override fun syncAttributes(notes: List<PNote>, symbols: List<String?>, startIndex: Int, attrs: MutableList<PhonemeAttributes>) {
        val s = singerOrNull ?: return
        if (symbols.isEmpty() || notes.isEmpty()) return
        val tone = notes[0].tone
        val n = symbols.size
        val (curUN, nextUN) = uNoteAt(notes[0].position)
        val curIdx = if (curUN != null) unotes.indexOf(curUN) else -1
        val prevUN = if (curIdx > 0) unotes[curIdx - 1] else null
        val noteStart = notes[0].position
        val noteEnd = notes.last().position + notes.last().duration
        val isPhraseStart = prevUN == null || noteStart > prevUN.position + prevUN.duration + 10
        val isPhraseEnd = nextUN == null || nextUN.position > noteEnd + 10
        if (isPhraseStart) runningOto = null

        val chunks = Array(n) { "" }
        val cands = arrayOfNulls<List<AltCandidate>>(n)
        for (i in 0 until n) {
            val attr = attrs.firstOrNull { it.index == startIndex + i }
            val clean = getPureAlias(symbols[i], s)
            chunks[i] = formatForChunking(clean)
            val color = attr?.voiceColor ?: ""
            val shiftTone = tone + (attr?.toneShift ?: 0)
            val manual = attr?.alternate
            cands[i] = if (manual != null) {
                tryGetMappedOtoAnyFormat(s, clean.lowercase(), manual, shiftTone, color)?.let { listOf(candidateOf(manual, it)) }
                    ?: getCandidates(clean, s, shiftTone, color)
            } else getCandidates(clean, s, shiftTone, color)
        }
        var initialPrev: AltCandidate? = null
        var initialPrevChunk = ""
        val ro = runningOto
        if (!isPhraseStart && ro != null) { initialPrev = candidateOf(0, ro); initialPrevChunk = formatForChunking(getPureAlias(ro.alias, s)) }
        var nextCands: List<AltCandidate>? = null
        var nextChunk = ""
        if (!isPhraseEnd && nextUN != null) {
            val ns = getSymbolsNoOverride(PNote(nextUN.lyric, nextUN.tone, 0, 0))
            if (ns != null && ns.isNotEmpty()) {
                val nf = getPureAlias(ns[0], s)
                nextChunk = formatForChunking(nf)
                nextCands = getCandidates(nf, s, nextUN.tone, "")
            }
        }
        val dp = Array(n) { IntArray(cands[it]!!.size) }
        val parent = Array(n) { IntArray(cands[it]!!.size) }
        for (c in cands[0]!!.indices) { dp[0][c] = scoreTransition(cands[0]!![c], initialPrev, chunks[0], initialPrevChunk); parent[0][c] = -1 }
        for (i in 1 until n) {
            for (ci in cands[i]!!.indices) {
                var best = Int.MIN_VALUE; var bp = 0
                for (pi in cands[i - 1]!!.indices) {
                    val total = dp[i - 1][pi] + scoreTransition(cands[i]!![ci], cands[i - 1]!![pi], chunks[i], chunks[i - 1])
                    if (total > best) { best = total; bp = pi }
                }
                dp[i][ci] = best; parent[i][ci] = bp
            }
        }
        if (!nextCands.isNullOrEmpty()) {
            for (c in cands[n - 1]!!.indices) {
                var bonus = 0
                for (nc in nextCands) { val f = scoreTransition(nc, cands[n - 1]!![c], nextChunk, chunks[n - 1]); if (f > bonus) bonus = f }
                dp[n - 1][c] += bonus
            }
        }
        var bestEnd = 0; var hi = Int.MIN_VALUE
        for (c in cands[n - 1]!!.indices) if (dp[n - 1][c] > hi) { hi = dp[n - 1][c]; bestEnd = c }
        val pick = IntArray(n)
        var cur = bestEnd
        for (i in n - 1 downTo 0) { pick[i] = cur; cur = parent[i][cur] }
        for (i in 0 until n) {
            val gi = startIndex + i
            val ei = attrs.indexOfFirst { it.index == gi }
            var attr = if (ei >= 0) attrs[ei] else PhonemeAttributes(gi)
            val cs = cands[i]!!
            var p = pick[i]
            if (p < 0 || p >= cs.size) p = 0
            if (cs.isNotEmpty()) {
                val chosen = cs[p]
                if (attr.alternate == null && chosen.alt > 0) attr = attr.copy(alternate = chosen.alt)
                if (chosen.oto != null) runningOto = chosen.oto
            }
            if (ei >= 0) attrs[ei] = attr else attrs.add(attr)
        }
        if (isPhraseEnd) runningOto = null
    }

    // ---------------- syllables ----------------
    private fun j(a: Array<String>, sep: String = "") = a.joinToString(sep)
    private fun ArrayList<String?>.tryAdd(tone: Int, vararg t: String?) = tryAddPhoneme(this, tone, *t)

    override fun processSyllable(syllableIn: Syllable): List<String?> {
        val syllable = syllableIn.copy()
        syllable.prevV = if (syllable.prevV in tails) "" else syllable.prevV
        val replacedPrevV = replacePhoneme(syllable.prevV, syllable.tone)
        val prevV = if (replacedPrevV.isEmpty()) "" else replacedPrevV
        val cc = syllable.cc.map { replacePhoneme(it, syllable.tone) }.toTypedArray()
        val v = replacePhoneme(syllable.v, syllable.vowelTone)
        var basePhoneme: String?
        val phonemes = ArrayList<String?>()
        var lastC = cc.size - 1
        var firstC = 0
        val currentWordCc = syllable.currentWordCc.map { replacePhoneme(it, syllable.tone) }.toTypedArray()
        val previousWordCc = syllable.previousWordCc.map { replacePhoneme(it, syllable.tone) }.toTypedArray()
        val prevWordConsonantsCount = syllable.prevWordConsonantsCount
        val vt = syllable.vowelTone; val st = syllable.tone

        if (syllable.isStartingV) {
            basePhoneme = aliasFormat(v, "startingV", vt, "")
        } else if (syllable.isVV) {
            if (!canMakeAliasExtension(syllable)) {
                val vvSpace = "$prevV $v"; val vvNoSpace = "$prevV$v"
                val validVvSpace = validateAlias(vvSpace, vt); val validVvNoSpace = validateAlias(vvNoSpace, vt)
                if (hasOto(vvSpace, vt)) basePhoneme = vvSpace
                else if (hasOto(validVvSpace, vt)) basePhoneme = validVvSpace
                else if (hasOto(vvNoSpace, vt)) basePhoneme = vvNoSpace
                else if (hasOto(validVvNoSpace, vt)) basePhoneme = validVvNoSpace
                else if (diphthongSplits.containsKey(prevV) || diphthongTails.containsKey(prevV)) {
                    val cv: String
                    if (diphthongSplits.containsKey(prevV)) {
                        val split = diphthongSplits[prevV]!!
                        val vc = aliasFormat(split[0].replace("{v}", v), "vcEx", st, prevV)
                        cv = aliasFormat(split[1].replace("{v}", v), "dynMid", vt, "")
                        phonemes.tryAdd(st, vc, validateAlias(vc, st))
                    } else {
                        val tail = diphthongTails[prevV]!!
                        val vcSpace = aliasFormat("$prevV $tail", "vcEx", st, prevV)
                        val vcNoSpace = aliasFormat("$prevV$tail", "vcEx", st, prevV)
                        cv = aliasFormat("$tail $v", "dynMid", vt, "")
                        phonemes.tryAdd(st, vcSpace, validateAlias(vcSpace, st), vcNoSpace, validateAlias(vcNoSpace, st))
                    }
                    val validCv = validateAlias(cv, vt); val validV = validateAlias(v, vt)
                    if (hasOto(cv, vt)) basePhoneme = cv
                    else if (hasOto(validCv, vt)) basePhoneme = validCv
                    else if (hasOto(v, vt)) basePhoneme = v
                    else if (hasOto(validV, vt)) basePhoneme = validV
                    else {
                        basePhoneme = validateAlias(aliasFormat("- $v", "dynMid", vt, ""), vt)
                        phonemes.add(validateAlias(aliasFormat("$prevV -", "dynMid", st, ""), st))
                    }
                } else {
                    val validV = validateAlias(v, vt)
                    if (hasOto(v, vt)) basePhoneme = v
                    else if (hasOto(validV, vt)) basePhoneme = validV
                    else {
                        basePhoneme = validateAlias(aliasFormat("- $v", "dynMid", vt, ""), vt)
                        phonemes.add(validateAlias(aliasFormat("$prevV -", "dynMid", st, ""), st))
                    }
                }
            } else basePhoneme = null
        } else if (syllable.isStartingCVWithOneConsonant) {
            val rcv = "- ${cc[0]} $v"; val rcv1 = "- ${cc[0]}$v"; val crv = "${cc[0]} $v"
            if (hasOto(rcv, vt) || hasOto(validateAlias(rcv, vt), vt) || (hasOto(rcv1, vt) || hasOto(validateAlias(rcv1, vt), vt))) {
                basePhoneme = aliasFormat("${cc[0]} $v", "dynStart", vt, "")
            } else {
                basePhoneme = aliasFormat("${cc[0]} $v", "dynMid", vt, "")
                var foundStart = false
                for (len in cc[0].length downTo 1) {
                    val c = cc[0].substring(0, len)
                    val target = aliasFormat(c, "cc_start", vt, ""); val valid = validateAlias(target, vt)
                    if (hasOto(target, vt) || hasOto(valid, vt)) { phonemes.tryAdd(st, target, valid); foundStart = true; break }
                }
                if (!foundStart) phonemes.tryAdd(st, aliasFormat(cc[0], "cc_start", vt, ""), validateAlias(aliasFormat(cc[0], "cc_start", vt, ""), vt))
                @Suppress("UNUSED_EXPRESSION") crv
            }
        } else if (syllable.isStartingCVWithMoreThanOneConsonant) {
            val rccv = "- ${j(cc)} $v"; val rccv1 = "- ${j(cc)}$v"
            val crv = "${cc.last()} $v"; val crv1 = "${cc.last()}$v"
            val ccv = "${j(cc)} $v"; val ccv1 = "${j(cc)}$v"
            if (hasOto(rccv, vt) || hasOto(validateAlias(rccv, vt), vt) || hasOto(rccv1, vt) || hasOto(validateAlias(rccv1, vt), vt)) {
                basePhoneme = aliasFormat("${j(cc)} $v", "dynStart", vt, "")
                lastC = 0
            } else {
                if (!phoneticHint && (hasOto(ccv, vt) || hasOto(validateAlias(ccv, vt), vt) || hasOto(ccv1, vt) || hasOto(validateAlias(ccv1, vt), vt))) {
                    basePhoneme = aliasFormat("${j(cc)} $v", "dynMid", vt, "")
                    lastC = 0
                } else if (hasOto(crv, vt) || hasOto(validateAlias(crv, vt), vt) || hasOto(crv1, vt) || hasOto(validateAlias(crv1, vt), vt)) {
                    basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                } else basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                if (!phoneticHint) {
                    for (i in cc.size downTo 2) {
                        val a = aliasFormat(j(cc.take(i).toTypedArray()), "cc_start", vt, "")
                        if (phonemes.tryAdd(st, a, validateAlias(a, vt))) { firstC = i - 1; break }
                    }
                }
                if (phonemes.isEmpty()) phonemes.tryAdd(st, aliasFormat(cc[0], "cc_start", vt, ""), validateAlias(aliasFormat(cc[0], "cc_start", vt, ""), vt))
            }
        } else { // VCV
            val vcv = "$prevV ${cc[0]}$v"; val vcv2 = "$prevV${cc[0]}$v"; val vcvEnd = "$prevV${cc[0]} $v"
            val vccv = "$prevV ${j(cc)}$v"; val vccv3 = "$prevV${j(cc)}"
            val crv = "${cc.last()} $v"; val cv = "${cc.last()}$v"
            val same = areTonesFromTheSameSubbank(st, vt)
            if (same && syllable.isVCVWithOneConsonant && (hasOto(vcv, vt) && hasOto(validateAlias(vcv), vt)) && prevWordConsonantsCount == 0 && currentWordCc.size == 1) {
                basePhoneme = vcv
            } else if (same && syllable.isVCVWithOneConsonant && (hasOto(vcv2, vt) && hasOto(validateAlias(vcv2), vt)) && prevWordConsonantsCount == 0 && currentWordCc.size == 1) {
                basePhoneme = vcv2
            } else if (same && syllable.isVCVWithOneConsonant && prevWordConsonantsCount == 1 && currentWordCc.isEmpty() && (hasOto(vcvEnd, vt) && hasOto(validateAlias(vcvEnd), vt))) {
                basePhoneme = vcvEnd
            } else if (same && syllable.isVCVWithOneConsonant && (!hasOto(vcvEnd, vt) && !hasOto(validateAlias(vcvEnd), vt)) && (hasOto(vcv, vt) && hasOto(validateAlias(vcv), vt))) {
                basePhoneme = vcv
            } else if (same && syllable.isVCVWithMoreThanOneConsonant && (hasOto(vccv, vt) && hasOto(validateAlias(vccv), vt)) && prevWordConsonantsCount == 0) {
                basePhoneme = vccv; lastC = 0
            } else if (same && syllable.isVCVWithMoreThanOneConsonant && (hasOto(vccv3, vt) && hasOto(validateAlias(vccv3), vt))) {
                basePhoneme = aliasFormat("$prevV ${j(cc)}$v", "dynMid", vt, ""); lastC = 0
            } else {
                basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                for (i in firstC until cc.size - 1) {
                    val ccv = "${j(cc)} $v"; val ccv1 = "${j(cc)}$v"
                    if (currentWordCc.size >= 2) {
                        if (!phoneticHint && (hasOto(ccv, vt) || hasOto(validateAlias(ccv), vt) || hasOto(ccv1, vt) || hasOto(validateAlias(ccv1), vt))) {
                            basePhoneme = aliasFormat("${j(cc)} $v", "dynMid", vt, ""); lastC = i; break
                        } else basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                    } else if (currentWordCc.size == 1 && previousWordCc.size == 1) {
                        basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                    }
                }
                @Suppress("UNUSED_EXPRESSION") crv; @Suppress("UNUSED_EXPRESSION") cv
                var i = lastC + 1
                while (i >= 0) {
                    val vcc = "$prevV ${j(cc.take(2).toTypedArray())}"
                    val vc = "$prevV ${cc[0]}"
                    aliasFormat("$v -", "ending", st, "")
                    var ccvFlag = false
                    if (!phoneticHint && currentWordCc.size >= 2 && hasOto(aliasFormat("${j(cc)} $v", "dynMid", vt, ""), vt)) ccvFlag = true
                    var lastVC = false
                    for (len in cc[0].length downTo 1) {
                        val c = cc[0].substring(0, len)
                        val vcTry = "$prevV $c"
                        val hasVC = hasOto(vc, st) || hasOto(validateAlias(vc, st), st)
                        if (!hasVC && (hasOto(vcTry, st) || hasOto(validateAlias(vcTry, st), st))) {
                            phonemes.tryAdd(st, vcTry, validateAlias(vcTry, st)); lastVC = true; break
                        }
                    }
                    if (lastVC) break
                    if ((hasOto(vcc, st) || hasOto(validateAlias(vcc, st), st)) && ccvFlag) {
                        phonemes.tryAdd(st, vcc, validateAlias(vcc, st)); firstC = 1; break
                    } else if (hasOto(vc, st) || hasOto(validateAlias(vc, st), st)) {
                        phonemes.tryAdd(st, vc, validateAlias(vc, st)); break
                    }
                    i--
                }
            }
        }
        var i = firstC
        while (i < lastC) {
            val ccv = "${j(cc.drop(i + 1).toTypedArray())} $v"
            val ccv1 = "${j(cc.drop(i + 1).toTypedArray())}$v"
            var cc1 = j(cc.drop(i).toTypedArray(), " ")
            val lcv = "${cc.last()} $v"
            val cv = "${cc.last()}$v"
            for (len in cc[i + 1].length downTo 1) {
                val c = cc[i + 1].substring(0, len)
                val ccTry = "${cc[i]} $c"
                if (hasOto(ccTry, st) && !(hasOto(cc1, st) || hasOto(validateAlias(cc1, st), st))) { cc1 = ccTry; break }
            }
            if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
            if (!hasOto(cc1, st)) cc1 = "${cc[i]} ${cc[i + 1]}"
            if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
            if (!hasOto(cc1, st) || (!hasOto(validateAlias(cc1, st), st) && !hasOto("${cc[i]} ${cc[i + 1]}", st))) {
                cc1 = ccFallback(cc[i], cc[i + 1], vt, st, phonemes, cc1)
            }
            if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
            if (currentWordCc.size >= 2) {
                if (!phoneticHint && (hasOto(ccv, vt) || hasOto(validateAlias(ccv, vt), vt) || hasOto(ccv1, vt) || hasOto(validateAlias(ccv1, vt), vt))) {
                    basePhoneme = aliasFormat("${j(cc.drop(i + 1).toTypedArray())} $v", "dynMid", vt, ""); lastC = i
                } else if (hasOto(cv, vt) || hasOto(validateAlias(cv, vt), vt) || hasOto(lcv, vt) || hasOto(validateAlias(lcv, vt), vt) && hasOto(cc1, vt) && !hasOto(ccv, vt)) {
                    basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                }
                if (!phoneticHint && hasOto("${cc[i]} ${j(cc.drop(i + 1).toTypedArray())}", st)) { cc1 = "${cc[i]} ${j(cc.drop(i + 1).toTypedArray())}"; lastC = i }
                if (cc[i + 1] in liquid || cc[i + 1] in semivowel || validateAlias(cc[i + 1]) in liquid || validateAlias(cc[i + 1]) in semivowel) glides(cc1)
            } else if (currentWordCc.size == 1 && previousWordCc.size == 1) {
                basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                if (!hasOto(cc1, st)) cc1 = "${cc[i]} ${cc[i + 1]}"
            }
            if (i + 1 < lastC) {
                if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
                if (!hasOto(cc1, st)) cc1 = "${cc[i]} ${cc[i + 1]}"
                if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
                if (!hasOto(cc1, st) || (!hasOto(validateAlias(cc1, st), st) && !hasOto("${cc[i]} ${cc[i + 1]}", st))) {
                    cc1 = ccFallback(cc[i], cc[i + 1], vt, st, phonemes, cc1)
                }
                if (!hasOto(cc1, st)) cc1 = validateAlias(cc1, st)
                if (currentWordCc.size >= 2) {
                    if (!phoneticHint && (hasOto(ccv, vt) || hasOto(validateAlias(ccv, vt), vt) || hasOto(ccv1, vt) || hasOto(validateAlias(ccv1, vt), vt))) {
                        basePhoneme = aliasFormat("${j(cc.drop(i + 1).toTypedArray())} $v", "dynMid", vt, ""); lastC = i
                    } else if (hasOto(cv, vt) || hasOto(validateAlias(cv, vt), vt) || hasOto(lcv, vt) || hasOto(validateAlias(lcv, vt), vt) && hasOto(cc1, vt) && !hasOto(ccv, vt)) {
                        basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                    }
                    if (!phoneticHint && hasOto("${cc[i]} ${j(cc.drop(i + 1).toTypedArray())}", st)) cc1 = "${cc[i]} ${j(cc.drop(i + 1).toTypedArray())}"
                    if (cc[i + 1] in liquid || cc[i + 1] in semivowel || validateAlias(cc[i + 1]) in liquid || validateAlias(cc[i + 1]) in semivowel) glides(cc1)
                } else if (currentWordCc.size == 1 && previousWordCc.size == 1) {
                    basePhoneme = aliasFormat("${cc.last()} $v", "dynMid", vt, "")
                    if (!hasOto(cc1, st)) { cc1 = "${cc[i]} ${cc[i + 1]}"; lastC = i }
                }
                if (hasOto(cc1, st) && hasOto(cc1, st) && !cc1.contains(j(cc.drop(i).toTypedArray()))) {
                    phonemes.add(cc1)
                } else if (phonemes.tryAdd(st, cc1, validateAlias(cc1, st))) {
                    if (cc1.contains(j(cc.drop(i + 1).toTypedArray(), " "))) i++
                } else {
                    if (previousWordCc.contains(cc1) == currentWordCc.contains(cc1)) cc1 = validateAlias(cc1, st)
                    else phonemes.tryAdd(st, cc1, cc[i], validateAlias(cc[i], st))
                }
            } else {
                phonemes.tryAdd(st, cc1)
            }
            i++
        }
        phonemes.add(basePhoneme)
        return phonemes
    }

    /** "CC FALLBACKS" block shared by both places it appears in OpenUtau. Returns the new cc1. */
    private fun ccFallback(c1: String, c2: String, vt: Int, st: Int, phonemes: ArrayList<String?>, cc1: String): String {
        val c1Ex = c1 in consExceptions; val c2Ex = c2 in consExceptions
        return when {
            !c1Ex && !c2Ex -> { phonemes.tryAdd(st, validateAlias(aliasFormat(c1, "cc_endB", vt, ""), vt)); cc1 }
            c1Ex && !c2Ex -> aliasFormat(c2, "cc_inB", vt, "")
            !c1Ex && c2Ex -> aliasFormat(c1, "cc_endB", vt, "")
            else -> ""
        }
    }

    override fun processEnding(ending: Ending): List<String?> {
        val prevV = replacePhoneme(ending.prevV, ending.tone)
        val cc = ending.cc.map { replacePhoneme(it, ending.tone) }.toTypedArray()
        val v = replacePhoneme(ending.prevV, ending.tone)
        val phonemes = ArrayList<String?>()
        val lastC = cc.size - 1
        var firstC = 0
        val t = if (ending.hasTail) replacePhoneme(ending.tail, ending.tone) else "-"
        val et = ending.tone
        if (ending.isEndingV) {
            val vR = "$prevV $t"; val vR2 = "$prevV$t"
            if (hasOto(vR, et) || hasOto(validateAlias(vR, et), et) || hasOto(vR2, et) || hasOto(validateAlias(vR2, et), et)) {
                phonemes.tryAdd(et, aliasFormat(prevV, "ending", et, "", t), validateAlias(aliasFormat(prevV, "ending", et, "", t), et))
            }
        } else if (ending.isEndingVCWithOneConsonant) {
            val vc = "$prevV ${cc[0]}"; val vcr = "$prevV ${cc[0]}$t"; val vcr2 = "$prevV${cc[0]} $t"; val vcr3 = "$prevV ${cc[0]} $t"; val vcr4 = "$prevV${cc[0]}$t"
            if (cc[0] !in romajiException) {
                if (hasOto(vcr, et) || hasOto(validateAlias(vcr, et), et) || (hasOto(vcr2, et) || hasOto(validateAlias(vcr2, et), et))) {
                    phonemes.tryAdd(et, aliasFormat("$v ${cc[0]}", "dynEnd", et, "", t), validateAlias(aliasFormat("$v ${cc[0]}", "dynEnd", et, "", t), et))
                } else if (hasOto(vcr3, et) || hasOto(validateAlias(vcr3, et), et)) {
                    phonemes.tryAdd(et, vcr3, validateAlias(vcr3, et))
                } else if (hasOto(vcr4, et) || hasOto(validateAlias(vcr4, et), et)) {
                    phonemes.tryAdd(et, vcr4, validateAlias(vcr4, et))
                } else if (hasOto(vc, et) || hasOto(validateAlias(vc, et), et)) {
                    phonemes.tryAdd(et, vc, validateAlias(vc, et))
                    if (vc.contains(cc[0])) phonemes.tryAdd(et, aliasFormat(cc[0], "ending", et, "", t), validateAlias(aliasFormat(cc[0], "ending", et, "", t), et))
                } else {
                    for (len in cc[0].length downTo 1) {
                        val vcTry = "$prevV ${cc[0].substring(0, len)}"
                        if (hasOto(vcTry, et) || hasOto(validateAlias(vcTry, et), et)) { phonemes.tryAdd(et, vcTry, validateAlias(vcTry, et)); break }
                    }
                    if (vc.contains(cc[0])) phonemes.tryAdd(et, aliasFormat(cc[0], "ending", et, "", t), validateAlias(aliasFormat(cc[0], "ending", et, "", t), et))
                }
            }
        } else {
            for (i in lastC downTo 0) {
                val vr = "$v $t"; val vr1 = "$v R"; val vr2 = "$v$t"
                val vcc = "$v ${j(cc.take(2).toTypedArray())}$t"
                val vcc2 = "$v${j(cc.take(2).toTypedArray(), " ")} $t"
                val vcc3 = "$v${j(cc.take(2).toTypedArray(), " ")}"
                val vcc4 = "$v ${j(cc.take(2).toTypedArray())}"
                val vc = "$v ${cc[0]}"
                if (cc[0] !in romajiException) {
                    if (i == 0) {
                        if (hasOto(vr, et) || hasOto(validateAlias(vr, et), et) || hasOto(vr2, et) || hasOto(validateAlias(vr2, et), et) || hasOto(vr1, et) || hasOto(validateAlias(vr1, et), et) && !hasOto(vc, et)) {
                            phonemes.tryAdd(et, aliasFormat(v, "ending", et, "", t), validateAlias(aliasFormat(v, "ending", et, "", t), et))
                        }
                        break
                    } else if (hasOto(vcc, et) || hasOto(validateAlias(vcc, et), et) && lastC == 1) {
                        phonemes.tryAdd(et, vcc, validateAlias(vcc, et)); firstC = 1; break
                    } else if (hasOto(vcc2, et) || hasOto(validateAlias(vcc2, et), et) && lastC == 1) {
                        phonemes.tryAdd(et, vcc2, validateAlias(vcc2, et)); firstC = 1; break
                    } else if (!phoneticHint && (hasOto(vcc3, et) || hasOto(validateAlias(vcc3, et), et))) {
                        phonemes.tryAdd(et, vcc3, validateAlias(vcc3, et))
                        if (vcc3.endsWith(cc.last()) && lastC == 1 && cc.last() in consonants) {
                            phonemes.tryAdd(et, aliasFormat(cc.last(), "ending", et, "", t), validateAlias(aliasFormat(cc.last(), "ending", et, "", t), et))
                        }
                        firstC = 1; break
                    } else if (!phoneticHint && (hasOto(vcc4, et) || hasOto(validateAlias(vcc4, et), et))) {
                        phonemes.tryAdd(et, vcc4, validateAlias(vcc4, et))
                        if (vcc4.endsWith(cc.last()) && lastC == 1 && cc.last() in consonants) {
                            phonemes.tryAdd(et, aliasFormat(cc.last(), "ending", et, "", t), validateAlias(aliasFormat(cc.last(), "ending", et, "", t), et))
                        }
                        firstC = 1; break
                    } else if (hasOto(vcc, et) && !hasOto(validateAlias(vcc, et), et)
                        || !hasOto(vcc2, et) && hasOto(validateAlias(vcc2, et), et)
                        || !hasOto(vcc3, et) && hasOto(validateAlias(vcc3, et), et)
                        || !hasOto(vcc4, et) && hasOto(validateAlias(vcc4, et), et)) {
                        phonemes.tryAdd(et, vc, validateAlias(vc, et)); break
                    } else {
                        for (len in cc[0].length downTo 1) {
                            val vcTry = "$prevV ${cc[0].substring(0, len)}"
                            if (hasOto(vcTry, et) || hasOto(validateAlias(vcTry, et), et)) { phonemes.tryAdd(et, vcTry, validateAlias(vcTry, et)); break }
                        }
                        break
                    }
                }
            }
            var i = firstC
            while (i < lastC) {
                val remaining = cc.size - i
                var matched = false
                if (!phoneticHint && remaining >= 2) {
                    var clusterLength = minOf(3, remaining)
                    while (clusterLength >= 2) {
                        if (i + clusterLength == cc.size) {
                            val cluster = cc.drop(i).take(clusterLength)
                            val patterns = arrayListOf(cluster.joinToString(""))
                            if (clusterLength == 3) { patterns.add("${cluster[0]} ${cluster[1]}${cluster[2]}"); patterns.add("${cluster[0]}${cluster[1]} ${cluster[2]}"); patterns.add("${cluster[0]} ${cluster[1]} ${cluster[2]}") }
                            else patterns.add("${cluster[0]} ${cluster[1]}")
                            loop@ for (p in patterns) for (h in arrayOf(t, " $t")) {
                                val cand = "$p$h"
                                if (phonemes.tryAdd(et, cand, validateAlias(cand, et))) { matched = true; i += clusterLength - 1; break@loop }
                            }
                            if (matched) break
                        }
                        clusterLength--
                    }
                }
                if (matched) { i++; continue }
                var cc1 = "${cc[i]} ${cc[i + 1]}"
                for (len in cc[i + 1].length downTo 1) {
                    val ccTry = "${cc[i]} ${cc[i + 1].substring(0, len)}"
                    if (hasOto(ccTry, et) && !(hasOto(cc1, et) || hasOto(validateAlias(cc1, et), et))) { cc1 = ccTry; break }
                }
                val pair = "${cc[i]} ${cc[i + 1]}"
                val hasCc1 = hasOto(cc1, et) || hasOto(validateAlias(cc1, et), et) || hasOto(pair, et) || hasOto(validateAlias(pair, et), et)
                if (i < cc.size - 2) {
                    if (hasCc1) phonemes.tryAdd(et, cc1, validateAlias(cc1, et), pair, validateAlias(pair, et))
                    else phonemes.tryAdd(et, validateAlias(aliasFormat(cc[i], "cc_endB", et, ""), et), aliasFormat(cc[i], "cc_endB", et, ""), "${cc[i]} $t", cc[i])
                } else {
                    if (hasCc1) {
                        phonemes.tryAdd(et, cc1, validateAlias(cc1, et), pair, validateAlias(pair, et))
                    } else {
                        phonemes.tryAdd(et, validateAlias(aliasFormat(cc[i], "cc_endB", et, ""), et), aliasFormat(cc[i], "cc_endB", et, ""), "${cc[i]} $t", cc[i])
                    }
                    phonemes.tryAdd(et, validateAlias(aliasFormat(cc[i + 1], "ending", et, "", t), et), aliasFormat(cc[i + 1], "ending", et, "", t),
                        "${cc[i + 1]} $t", validateAlias("${cc[i + 1]} $t", et), cc[i + 1])
                }
                i++
            }
        }
        return phonemes
    }

    private fun aliasFormat(alias: String, type: String, tone: Int, prevV: String, t: String = "-"): String {
        val formats = mapOf(
            "dynStart" to arrayOf(""), "dynMid" to arrayOf(""), "dynMid_vv" to arrayOf(""), "dynEnd" to arrayOf(""),
            "startingV" to arrayOf("-", "- ", "_", ""), "vcEx" to arrayOf("$prevV ", prevV), "vvExtend" to arrayOf("", "_", "-", "- "),
            "cv" to arrayOf("-", "", "- ", "_"), "cvStart" to arrayOf("-", "- ", "_"), "ending" to arrayOf(" $t", t),
            "ending_mix" to arrayOf(t, " $t", "--"), "cc" to arrayOf("", "-", "- ", "_"), "cc_start" to arrayOf("- ", "-", "_"),
            "cc_end" to arrayOf(" $t", t, ""), "cc_inB" to arrayOf("_", "-", "- "), "cc_endB" to arrayOf("_", t, " $t"),
            "cc_mix" to arrayOf(" $t", " R", t, "", "_", "$t ", t), "cc1_mix" to arrayOf("", " -", "-", " R", "_", "- ", "-"),
        )
        if (!formats.containsKey(type) && !type.contains("dynamic")) return alias
        fun tryList(list: List<String>): String? {
            for (variation in list) {
                if (hasOto(variation, tone)) return variation
                val va = validateAlias(variation, tone)
                if (hasOto(va, tone)) return va
            }
            return null
        }
        fun split(a: String, swap: Boolean): Pair<String, String> {
            if (a.contains(" ")) { val p = a.split(' '); return if (swap) p[1] to p[0] else p[0] to p[1] }
            return a to ""
        }
        if (type.contains("dynStart")) {
            val (c, vw) = split(alias, false)
            tryList(listOf("- $c$vw", "- $c $vw", "-$c $vw", "-$c$vw", "-${c}_$vw", "- ${c}_$vw"))?.let { return it }
        }
        if (type.contains("dynMid")) {
            val (c, vw) = split(alias, false)
            tryList(listOf("$c$vw", "$c $vw", "${c}_$vw"))?.let { return it }
        }
        if (type.contains("dynEnd")) {
            val (c, vw) = split(alias, true)
            tryList(listOf("$vw$c -", "$vw $c-", "$vw$c-", "$vw $c -"))?.let { return it }
        }
        val toTry = formats[type]!!
        var counter = 0
        for (format in toTry) {
            val af = if (type.contains("mix") && counter < 4) { val r = if (counter % 2 == 0) "$alias$format" else "$format$alias"; counter++; r }
            else if (type.contains("end") || type.contains("End") && !type.contains("dynEnd")) "$alias$format"
            else "$format$alias"
            if (hasOto(af, tone)) return af
            val va = validateAlias(af, tone)
            if (hasOto(va, tone)) return va
        }
        return alias
    }

    override fun getHardcodedFallback(alias: String, tone: Int, suppressedTokens: Set<String>): String? {
        var vAlias = alias
        for ((k, v) in missingVphonemes.entries.sortedByDescending { it.key.length }) { if (k in suppressedTokens) continue; vAlias = vAlias.replace(k, v) }
        if (vAlias != alias && hasOto(vAlias, tone)) return vAlias
        var cAlias = alias
        for ((k, v) in missingCphonemes.entries.sortedByDescending { it.key.length }) { if (k in suppressedTokens) continue; cAlias = cAlias.replace(k, v) }
        if (cAlias != alias && hasOto(cAlias, tone)) return cAlias
        val ctx = applyContextualFallbacks(alias, tone, suppressedTokens)
        if (ctx != alias) return ctx
        return null
    }

    private fun m(vararg e: Pair<String, Array<String>>) = linkedMapOf(*e)
    private fun a(vararg s: String) = arrayOf(*s)
    private val vvVowel1Fallbacks = m("aa" to a("ah", "ay", "aw", "ae", "ao"), "ae" to a("eh", "aw", "ay", "ah", "aa"), "ah" to a("aa", "aw", "ay", "ae", "ao"),
        "ao" to a("aa", "ow", "ah", "ay", "ae"), "ax" to a("ah", "uh", "aa"), "eh" to a("ey", "ax"), "er" to a("r", "ah", "ax"), "ih" to a("iy", "eh"),
        "iy" to a("ih"), "uh" to a("uw"), "uw" to a("uh"), "aw" to a("ae", "aa", "ah", "ay"), "ay" to a("ah", "ae", "aw", "aa"), "ey" to a("eh", "ae"),
        "oy" to a("ow", "ao"), "ow" to a("oy", "ao"))
    private val vvVowel2Fallbacks = m("aa" to a("ah", "ay", "aw", "ae", "ao"), "ae" to a("eh", "aw", "ay", "ah", "aa"), "ah" to a("aa", "aw", "ay", "ae", "ao"),
        "ao" to a("aa", "ow", "ah", "ay", "ae"), "ax" to a("ah", "uh", "aa"), "eh" to a("ey", "ax"), "er" to a("r", "ah", "ax"), "ih" to a("iy", "eh"), "uh" to a("uw"))
    private val cvConsonantFallbacks = m("b" to a("p", "d", "v"), "ch" to a("sh", "jh"), "d" to a("p", "d", "v"), "dh" to a("d", "v"), "dx" to a("d"),
        "f" to a("hh", "p", "th"), "g" to a("k"), "hh" to a("f"), "jh" to a("ch"), "k" to a("g"), "l" to a("r"), "m" to a("n"), "n" to a("m"), "ng" to a("n"),
        "p" to a("b", "d"), "q" to a("-"), "r" to a("er", "w", "l"), "s" to a("z", "f"), "sh" to a("s", "zh"), "t" to a("d", "k"), "th" to a("s", "th"),
        "v" to a("b", "f", "zh"), "w" to a("uw", "uh"), "y" to a("iy"), "z" to a("s"), "zh" to a("sh", "jh", "ch"))
    private val cvVowelFallbacks = m("aa" to a("ah", "ay", "aw", "ae", "ao"), "ae" to a("eh", "aw", "ay", "ah", "aa"), "ah" to a("aa", "aw", "ay", "ae", "ao"),
        "ao" to a("aa", "ow", "ah", "ay", "ae"), "ax" to a("ah", "uh", "aa"), "eh" to a("ey", "ax"), "ih" to a("iy", "eh"), "iy" to a("ih"), "uh" to a("uw"),
        "uw" to a("uh"), "aw" to a("ae", "aa", "ah", "ay"), "ay" to a("ah", "ae", "aw", "aa"), "ey" to a("eh", "ae"), "oy" to a("ow", "ao"), "ow" to a("oy", "ao"))
    private val vcVowelFallbacks = m("aa" to a("ah", "ae", "ao"), "ae" to a("eh", "ah", "aa"), "ah" to a("aa", "ae", "ao"), "ao" to a("aa", "ow", "ah", "ae"),
        "ax" to a("ah", "aa", "uh"), "eh" to a("ah", "ey"), "er" to a("r", "ah", "ax"), "ih" to a("iy", "eh"), "iy" to a("ih"), "uh" to a("uw"), "uw" to a("uh"),
        "aw" to a("uw", "uh"), "ay" to a("iy", "ih", "y"), "ey" to a("iy", "ih", "y"), "oy" to a("iy", "ih", "y"), "ow" to a("uw", "uh"))
    private val vcConsonantFallbacks = m("b" to a("p", "d"), "ch" to a("t", "k", "q", "p", "g"), "d" to a("p", "b", "g"), "dh" to a("d", "v"), "dx" to a("d", "t", "r"),
        "f" to a("s", "th"), "g" to a("k", "p", "b"), "hh" to a("f", "th"), "jh" to a("d", "b", "g"), "k" to a("t", "d", "g"), "l" to a("r"), "m" to a("n"), "n" to a("m"),
        "ng" to a("n", "m"), "p" to a("b", "d", "g"), "q" to a("t", "-"), "r" to a("l", "w"), "s" to a("z", "f"), "sh" to a("s", "zh"), "t" to a("d", "k"),
        "th" to a("s", "th"), "v" to a("f", "b", "zh"), "w" to a("uw", "uh"), "y" to a("iy"), "z" to a("s"), "zh" to a("sh", "jh", "ch"))
    private val ccConsonant1Fallbacks = m("b" to a("p", "d"), "d" to a("p", "b", "g"), "dh" to a("d", "v"), "dx" to a("d", "t", "r"), "f" to a("s", "th"),
        "g" to a("k", "p", "b"), "hh" to a("f", "th"), "k" to a("g", "d", "t"), "l" to a("r"), "m" to a("n"), "n" to a("m"), "ng" to a("n", "m"), "p" to a("b", "d", "g"),
        "q" to a("t", "-"), "r" to a("w", "l"), "s" to a("z", "f"), "sh" to a("s", "zh"), "t" to a("d", "k"), "th" to a("s", "th"), "v" to a("f", "b", "zh"),
        "w" to a("uw", "uh"), "y" to a("iy", "ih"), "z" to a("s"), "zh" to a("sh", "jh", "ch"))
    private val ccConsonant2Fallbacks = m("b" to a("p", "d"), "ch" to a("sh", "jh"), "d" to a("p", "d", "v"), "dh" to a("d", "v"), "dx" to a("d"), "f" to a("hh", "p", "th"),
        "g" to a("k"), "hh" to a("f"), "jh" to a("ch"), "k" to a("g"), "l" to a("r"), "m" to a("n"), "n" to a("m"), "ng" to a("n"), "p" to a("b", "d"), "q" to a("-"),
        "r" to a("w", "l"), "s" to a("z", "f"), "sh" to a("s", "zh"), "t" to a("d", "k"), "th" to a("s", "th"), "v" to a("b", "f", "zh"), "w" to a("uw", "uh"),
        "y" to a("iy"), "z" to a("s"), "zh" to a("jh", "ch"))

    private fun applyContextualFallbacks(alias: String, tone: Int, suppressed: Set<String>?): String {
        var p1: String? = null; var p2: String? = null
        val hasSpace = alias.contains(' ')
        if (hasSpace) {
            val parts = alias.split(' ')
            if (parts.size == 2) { p1 = parts[0]; p2 = parts[1] }
        } else {
            for (ph1 in (vowels.toList() + consonants.toList() + listOf("-", "R")).sortedByDescending { it.length }) {
                if (alias.startsWith(ph1)) {
                    val rem = alias.substring(ph1.length)
                    if (rem in vowels || rem in consonants || rem == "-" || rem == "R") { p1 = ph1; p2 = rem; break }
                }
            }
        }
        if (p1 == null || p2 == null) return alias
        if (suppressed != null && p1 in suppressed && p2 in suppressed) return alias
        fun type(ph: String) = when { ph in tails -> 0; ph in vowels -> 1; ph in consonants -> 2; else -> -1 }
        val t1 = type(p1); val t2 = type(p2)
        var d1: Map<String, Array<String>> = emptyMap(); var d2: Map<String, Array<String>> = emptyMap()
        when {
            t1 == 2 && t2 == 1 -> { d1 = cvConsonantFallbacks; d2 = cvVowelFallbacks }
            t1 == 1 && t2 == 2 -> { d1 = vcVowelFallbacks; d2 = vcConsonantFallbacks }
            t1 == 2 && t2 == 2 -> { d1 = ccConsonant1Fallbacks; d2 = ccConsonant2Fallbacks }
            t1 == 1 && t2 == 1 -> { d1 = vvVowel2Fallbacks; d2 = vvVowel1Fallbacks }
            t1 == 0 && t2 == 1 -> d2 = cvVowelFallbacks
            t1 == 1 && t2 == 0 -> d1 = vcVowelFallbacks
            t1 == 0 && t2 == 2 -> d2 = cvConsonantFallbacks
            t1 == 2 && t2 == 0 -> d1 = vcConsonantFallbacks
        }
        return findValidCombination(p1, p2, d1, d2, tone, hasSpace) ?: alias
    }

    private fun findValidCombination(part1: String, part2: String, d1: Map<String, Array<String>>, d2: Map<String, Array<String>>, tone: Int, hasSpace: Boolean): String? {
        val o1 = listOf(part1) + (d1[part1]?.toList() ?: emptyList())
        val o2 = listOf(part2) + (d2[part2]?.toList() ?: emptyList())
        fun j2(a: String, b: String) = if (hasSpace) "$a $b" else "$a$b"
        if (o1.size > 1) for (x in o1.drop(1)) { val s = j2(x, part2); if (hasOto(s, tone)) return s }
        if (o2.size > 1) for (y in o2.drop(1)) { val s = j2(part1, y); if (hasOto(s, tone)) return s }
        if (o1.size > 1 && o2.size > 1) for (x in o1.drop(1)) for (y in o2.drop(1)) { val s = j2(x, y); if (hasOto(s, tone)) return s }
        return null
    }

    override val noGap = true

    override fun getTransitionBasicLengthMs(alias: String, tone: Int, attr: PhonemeAttributes?): Double {
        val otoLength = getTransitionBasicLengthMsByOto(alias, tone, attr)
        for ((symbol, value) in phonemeOverrides.entries.sortedByDescending { it.key.length }) {
            if (Regex("(?<![a-zA-Z])${Regex.escape(symbol)}(?![a-zA-Z])").containsMatchIn(alias)) return getTransitionBasicLengthMsByConstant() * value
        }
        return otoLength
    }
}
