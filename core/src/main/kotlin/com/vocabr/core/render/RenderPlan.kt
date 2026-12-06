package com.vocabr.core.render

import com.vocabr.core.music.TimeAxis
import com.vocabr.core.phonemizer.PhonemeAttributes
import com.vocabr.core.phonemizer.Phonemizer
import com.vocabr.core.phonemizer.PhonemizerContext
import com.vocabr.core.phonemizer.PhonemizerRunner
import com.vocabr.core.project.Note
import com.vocabr.core.project.Project
import com.vocabr.core.project.Track
import com.vocabr.core.voicebank.Oto
import com.vocabr.core.voicebank.Voicebank

/**
 * A phoneme placed on the timeline with its oto and the timing values OpenUtau computes in
 * UPhoneme.Validate (ported here: duration, auto preutterance/overlap adjustment, crossfade envelope).
 */
class RPhoneme(
    val note: Note,
    val groupNotes: List<Note>,
    val index: Int,
    val rawPhoneme: String,
    val phoneme: String,
    val rawPosition: Int,
    val position: Int,
    val phonemizerError: String?,
) {
    var oto: Oto? = null
    var error: String? = null
    var duration = 0
    var positionMs = 0.0
    var endMs = 0.0
    val durationMs get() = endMs - positionMs
    val end get() = position + duration
    var preutter = 0.0
    var overlap = 0.0
    var autoPreutter = 0.0
    var autoOverlap = 0.0
    var adjacent = false
    var overlapped = false
    var tailIntrude = 0.0
    var tailOverlap = 0.0
    /** 5 envelope points: x in ms relative to the phoneme position, y in % volume. */
    val envX = DoubleArray(5)
    val envY = DoubleArray(5)
    var prev: RPhoneme? = null
    var next: RPhoneme? = null
    var tone = note.tone
    val hasError get() = error != null

    val groupEnd get() = groupNotes.last().end

    fun fadeIn(): Double = if (!overlapped) 5.0 else overlap
    fun fadeOut(): Double = if (next == null || next?.overlapped != true) 35.0 else tailOverlap
}

class RenderPlan(
    val project: Project,
    val track: Track,
    val voicebank: Voicebank,
    val axis: TimeAxis,
    val phonemes: List<RPhoneme>,
    /** Phrases: runs of phonemes without gaps (each phrase is rendered and cached independently). */
    val phrases: List<List<RPhoneme>>,
) {
    fun phonemesOf(note: Note) = phonemes.filter { it.note === note }
    val missing get() = phonemes.filter { it.hasError }
}

object RenderPlanner {
    /** Plans the first track (convenience for single-track projects). */
    fun plan(project: Project, voicebank: Voicebank, phonemizer: Phonemizer): RenderPlan = plan(project, project.tracks[0], voicebank, phonemizer)

    fun plan(project: Project, track: Track, voicebank: Voicebank, phonemizer: Phonemizer): RenderPlan {
        val axis = TimeAxis(project.bpm)
        track.sortNotes()
        val notes = track.notes.toList()
        val byId = notes.associateBy { it.id }
        val input = notes.map { n ->
            PhonemizerRunner.InputNote(n.id, n.position, n.duration, n.tone, n.lyric, n.phoneticHint,
                listOf(PhonemeAttributes(0, Math.pow(2.0, 1.0 - n.velocity / 100.0), 0, null, n.voiceColor),
                    PhonemeAttributes(1, Math.pow(2.0, 1.0 - n.velocity / 100.0), 0, null, n.voiceColor),
                    PhonemeAttributes(2, Math.pow(2.0, 1.0 - n.velocity / 100.0), 0, null, n.voiceColor)))
        }
        phonemizer.context = PhonemizerContext(velocity = track.defaultVelocity)
        val results = PhonemizerRunner.run(input, phonemizer, voicebank, axis)
        val list = ArrayList<RPhoneme>()
        for (g in results) {
            val lead = byId[g.leadingNoteId] ?: continue
            val groupNotes = g.noteIds.mapNotNull { byId[it] }
            g.phonemes.forEachIndexed { i, p ->
                val ov = lead.override(i)
                val alias = ov?.phoneme?.takeIf { it.isNotBlank() } ?: p.phoneme
                val pos = p.position + (ov?.offset ?: 0)
                val rp = RPhoneme(lead, groupNotes, i, p.phoneme, alias, p.position, pos, p.error)
                // tone of the note under the phoneme start
                rp.tone = (groupNotes.lastOrNull { it.position <= pos } ?: lead).tone
                list.add(rp)
            }
        }
        for (i in list.indices) { list[i].prev = list.getOrNull(i - 1); list[i].next = list.getOrNull(i + 1) }
        for (p in list) validateDuration(p, axis)
        for (p in list) { validateOto(p, voicebank); validateOverlap(p); validateEnvelope(p) }
        // phrases
        val phrases = ArrayList<List<RPhoneme>>()
        var cur = ArrayList<RPhoneme>()
        for (p in list) {
            if (p.hasError) { if (cur.isNotEmpty()) phrases.add(cur); cur = ArrayList(); continue }
            val prev = cur.lastOrNull()
            if (prev != null && prev.end < p.position) { phrases.add(cur); cur = ArrayList() }
            cur.add(p)
        }
        if (cur.isNotEmpty()) phrases.add(cur)
        return RenderPlan(project, track, voicebank, axis, list, phrases)
    }

    private fun validateDuration(p: RPhoneme, axis: TimeAxis) {
        var duration = p.groupEnd - p.position
        val next = p.next
        if (next != null) {
            if (next.note !== p.note && p.groupEnd == next.note.position) duration = Int.MAX_VALUE
            duration = minOf(duration, next.position - p.position)
        }
        p.duration = duration
        p.positionMs = axis.tickPosToMsPos(p.position)
        p.endMs = axis.tickPosToMsPos(p.position + duration)
        if (duration <= 0) p.error = "Duração do fonema não é positiva."
        if (p.phonemizerError != null) p.error = p.phonemizerError
    }

    private fun validateOto(p: RPhoneme, vb: Voicebank) {
        if (p.hasError) return
        val oto = vb.tryGetOto(p.phoneme)
        if (oto == null) { p.error = "Sample não encontrado para \"${p.phoneme}\"."; return }
        p.oto = oto
    }

    private fun validateOverlap(p: RPhoneme) {
        if (p.hasError) return
        val oto = p.oto!!
        val consonantStretch = Math.pow(2.0, 1.0 - p.note.velocity / 100.0)
        p.autoOverlap = oto.overlap * consonantStretch
        p.autoPreutter = oto.preutter * consonantStretch
        p.adjacent = false
        p.tailIntrude = 0.0
        p.tailOverlap = 0.0
        val prev = p.prev?.takeIf { !it.hasError }
        if (prev != null) {
            val gapMs = p.positionMs - prev.endMs
            val prevDur = prev.durationMs
            var maxPreutter = p.autoPreutter
            if (gapMs <= 0) {
                p.adjacent = true
                if (p.autoOverlap > 0 && p.autoPreutter - p.autoOverlap > prevDur * 0.5) {
                    maxPreutter = prevDur * 0.5 / (p.autoPreutter - p.autoOverlap) * p.autoPreutter
                }
                maxPreutter = minOf(maxPreutter, prevDur)
                if (prev.preutter < 5) maxPreutter = minOf(maxPreutter, prevDur + prev.preutter - 5)
            } else if (gapMs < p.autoPreutter) {
                maxPreutter = gapMs
            }
            if (p.autoPreutter > maxPreutter) {
                val ratio = if (p.autoPreutter > 0) maxPreutter / p.autoPreutter else 0.0
                p.autoPreutter = maxPreutter
                p.autoOverlap *= ratio
            }
            if (p.autoOverlap < 0) p.autoOverlap = maxOf(p.autoOverlap, minOf(0.0, 35 - prevDur + p.autoPreutter))
        }
        val ov = p.note.override(p.index)
        p.preutter = maxOf(0.0, p.autoPreutter + (ov?.preutterDelta ?: 0.0))
        p.overlap = p.autoOverlap + (ov?.overlapDelta ?: 0.0)
        if (prev != null) {
            if (prev.durationMs - p.preutter < 5) p.overlap = maxOf(p.overlap, 5 - (prev.durationMs - p.preutter))
            prev.tailIntrude = if (p.adjacent) maxOf(p.preutter, p.preutter - p.overlap) else 0.0
            prev.tailOverlap = if (p.adjacent) maxOf(p.overlap, 0.0) else 0.0
            p.overlapped = p.adjacent && p.overlap > 0
            validateEnvelope(prev)
        }
    }

    private fun validateEnvelope(p: RPhoneme) {
        if (p.hasError || p.oto == null) return
        val vol = p.note.volume
        val atk = p.note.attack
        val dec = p.note.decay
        val x0 = -p.preutter
        val x1 = maxOf(x0 + 5, x0 + p.fadeIn())
        val x2 = maxOf(0.0, x1)
        val x4 = p.durationMs - p.tailIntrude + p.tailOverlap
        val x3 = maxOf(x2, x4 - p.fadeOut())
        p.envX[0] = x0; p.envX[1] = x1; p.envX[2] = x2; p.envX[3] = x3; p.envX[4] = x4
        p.envY[0] = 0.0; p.envY[1] = atk * vol / 100.0; p.envY[2] = vol; p.envY[3] = vol * (1 - dec / 100.0); p.envY[4] = 0.0
    }
}
