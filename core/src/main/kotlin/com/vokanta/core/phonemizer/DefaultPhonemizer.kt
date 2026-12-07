package com.vokanta.core.phonemizer

/** Port of OpenUtau.Core.DefaultPhonemizer: passes the lyric through, mapped by subbank. */
class DefaultPhonemizer : Phonemizer() {
    override val id = "default"
    override val name = "Default Phonemizer"
    override val tag = "DEFAULT"

    override fun process(notes: List<PNote>, prev: PNote?, next: PNote?, prevNeighbour: PNote?, nextNeighbour: PNote?, prevNeighbours: List<PNote>): PhonemizerResult {
        val n = notes[0]
        val attr = n.attr(0)
        val color = attr?.voiceColor ?: parentVoiceColor()
        val shift = attr?.toneShift ?: parentToneShift()
        val alt = attr?.alternate ?: parentAlternate()
        var alias = n.lyric
        val hit = (if (alt != null) singer.tryGetMappedOto(n.lyric + alt, n.tone + shift, color) else null)
            ?: singer.tryGetMappedOto(n.lyric, n.tone + shift, color)
        if (hit != null) alias = hit.alias
        return simple(alias)
    }
}
