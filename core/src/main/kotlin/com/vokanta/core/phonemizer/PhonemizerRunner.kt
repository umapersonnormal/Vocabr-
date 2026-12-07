package com.vokanta.core.phonemizer

import com.vokanta.core.music.TimeAxis
import com.vokanta.core.voicebank.Voicebank

/**
 * Groups notes and runs a phonemizer over them. Port of the core loop of OpenUtau.Api.PhonemizerRunner:
 * notes are processed from last to first; a note group's last duration is pushed back when the next
 * group's first phoneme starts before its end; phoneme positions are made absolute.
 */
object PhonemizerRunner {
    class InputNote(
        val id: Long,
        val position: Int,
        val duration: Int,
        val tone: Int,
        val lyric: String,
        val phoneticHint: String? = null,
        val attributes: List<PhonemeAttributes> = emptyList(),
    )

    class GroupResult(val leadingNoteId: Long, val noteIds: List<Long>, val phonemes: List<Phoneme>)

    fun isExtender(lyric: String) = lyric.startsWith("+")

    /** Romaji lyrics are converted to kana for Japanese phonemizers when the bank has no such alias. */
    fun normalizeLyric(lyric: String, phonemizer: Phonemizer, singer: Voicebank): String {
        val l = Phonemizer.nfc(lyric.trim())
        if (phonemizer.language != "JA" || l.isEmpty() || isExtender(l)) return l
        if (singer.tryGetOto(l) != null) return l
        val kana = Kana.romajiToHiragana(l) ?: return l
        return kana
    }

    fun group(notes: List<InputNote>): List<List<InputNote>> {
        val sorted = notes.sortedWith(compareBy({ it.position }, { it.tone }))
        val groups = ArrayList<MutableList<InputNote>>()
        for (n in sorted) {
            val last = groups.lastOrNull()?.last()
            if (isExtender(n.lyric) && last != null && last.position + last.duration >= n.position) groups.last().add(n)
            else groups.add(mutableListOf(n))
        }
        return groups
    }

    fun run(notes: List<InputNote>, phonemizer: Phonemizer, singer: Voicebank, axis: TimeAxis): List<GroupResult> {
        val groups = group(notes)
        val pgroups: List<MutableList<PNote>> = groups.map { g ->
            g.map { n ->
                PNote(if (isExtender(n.lyric)) n.lyric else normalizeLyric(n.lyric, phonemizer, singer), n.tone, n.position, n.duration,
                    n.phoneticHint?.takeIf { it.isNotBlank() }, n.attributes)
            }.toMutableList()
        }
        phonemizer.bindSinger(singer)
        phonemizer.setTiming(axis)
        phonemizer.setUp(pgroups)
        val result = arrayOfNulls<List<Phoneme>>(pgroups.size)
        for (i in pgroups.indices.reversed()) {
            val cur = pgroups[i]
            var prevIsNeighbour = false; var nextIsNeighbour = false
            var prevs: List<PNote>? = null; var prev: PNote? = null; var next: PNote? = null
            if (i > 0) {
                prevs = pgroups[i - 1]; prev = prevs[0]
                val pl = prevs.last()
                prevIsNeighbour = pl.position + pl.duration >= cur[0].position
            }
            if (i < pgroups.size - 1) {
                next = pgroups[i + 1][0]
                val tl = cur.last()
                nextIsNeighbour = tl.position + tl.duration >= next.position
            }
            val nextRes = if (i < pgroups.size - 1) result[i + 1] else null
            if (next != null && nextRes != null && nextRes.isNotEmpty()) {
                val end = cur.last().position + cur.last().duration
                val pushback = minOf(0, nextRes[0].position - end)
                val l = cur.last(); cur[cur.size - 1] = l.copy(duration = l.duration + pushback)
            }
            val res = try {
                phonemizer.process(cur, prev, next, if (prevIsNeighbour) prev else null, if (nextIsNeighbour) next else null,
                    if (prevIsNeighbour) prevs!! else emptyList()).phonemes
            } catch (e: Exception) {
                listOf(Phoneme("error", 0, error = e.message ?: e.toString()))
            }
            result[i] = res.map { it.copy(position = it.position + cur[0].position) }
        }
        phonemizer.cleanUp()
        return groups.mapIndexed { i, g -> GroupResult(g[0].id, g.map { it.id }, result[i] ?: emptyList()) }
    }
}
