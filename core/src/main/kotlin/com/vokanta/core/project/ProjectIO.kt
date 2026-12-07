package com.vokanta.core.project

import com.vokanta.core.music.MusicMath
import com.vokanta.core.util.Json
import com.vokanta.core.util.TextDecoding
import com.vokanta.core.util.b
import com.vokanta.core.util.d
import com.vokanta.core.util.i
import com.vokanta.core.util.l
import com.vokanta.core.util.s
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.io.IOException

/** Native project format (.vokanta, JSON). */
object ProjectSerializer {
    const val FORMAT = "vokanta-project"
    /** Also opens projects saved before the app was renamed (Vocab / Vocabr). */
    val ACCEPTED_FORMATS = setOf(FORMAT, "vocab-project", "vocabr-project")
    /** Project file extensions: current and the one used before the rename. */
    val EXTENSIONS = listOf(".vokanta", ".vocab")
    const val VERSION = 2

    fun toJson(p: Project): String = Json.write(toMap(p))

    /** Same content without indentation (internal snapshots: undo history, render jobs). */
    fun toCompactJson(p: Project): String = Json.write(toMap(p), indent = false)

    fun toMap(p: Project): Map<String, Any?> = linkedMapOf(
        "format" to FORMAT, "version" to VERSION,
        "name" to p.name, "bpm" to p.bpm, "beatPerBar" to p.beatPerBar, "beatUnit" to p.beatUnit,
        "resampler" to p.resamplerId, "wavtool" to p.wavtoolId,
        "render" to linkedMapOf("sampleRate" to p.render.sampleRate, "bitDepth" to p.render.bitDepth),
        "tracks" to p.tracks.map { trackMap(it) },
    )

    private fun trackMap(t: Track) = linkedMapOf(
        "id" to t.id, "name" to t.name, "voicebankId" to t.voicebankId, "phonemizerId" to t.phonemizerId,
        "audioFile" to t.audioFile, "audioOffset" to t.audioOffset,
        "volume" to t.volume, "mute" to t.mute, "solo" to t.solo, "color" to t.color, "defaultVelocity" to t.defaultVelocity,
        "curves" to listOf(curveMap(t.pitd), curveMap(t.dyn)),
        "notes" to t.notes.map { noteMap(it) },
    )

    private fun noteMap(n: Note) = linkedMapOf(
        "id" to n.id, "position" to n.position, "duration" to n.duration, "tone" to n.tone, "lyric" to n.lyric,
        "hint" to n.phoneticHint, "velocity" to n.velocity, "volume" to n.volume, "modulation" to n.modulation,
        "attack" to n.attack, "decay" to n.decay, "gender" to n.gender, "breathiness" to n.breathiness,
        "voiceColor" to n.voiceColor, "pitchAuto" to n.pitchAuto,
        "vibrato" to n.vibrato.let { v -> linkedMapOf("length" to v.length, "period" to v.period, "depth" to v.depth,
            "in" to v.fadeIn, "out" to v.fadeOut, "shift" to v.shift, "drift" to v.drift, "volLink" to v.volLink) },
        "pitch" to n.pitchPoints.map { listOf(it.x, it.y, it.shape.name.lowercase()) },
        "phonemeOverrides" to n.overrides.filter { !it.isEmpty }.map {
            linkedMapOf("index" to it.index, "phoneme" to it.phoneme, "offset" to it.offset,
                "preutterDelta" to it.preutterDelta, "overlapDelta" to it.overlapDelta)
        },
    )

    private fun curveMap(c: Curve) = linkedMapOf("abbr" to c.abbr, "xs" to c.xs, "ys" to c.ys)

    fun fromJson(text: String): Project {
        val m = Json.parse(text) as? Map<*, *> ?: throw IOException("Projeto inválido")
        if (m.s("format") !in ACCEPTED_FORMATS) throw IOException("Arquivo não é um projeto Vokanta")
        val p = Project()
        p.name = m.s("name") ?: p.name
        p.bpm = m.d("bpm", 120.0); p.beatPerBar = m.i("beatPerBar", 4); p.beatUnit = m.i("beatUnit", 4)
        p.resamplerId = m.s("resampler") ?: "psola"; p.wavtoolId = m.s("wavtool") ?: "convergence"
        (m["render"] as? Map<*, *>)?.let { p.render.sampleRate = it.i("sampleRate", 44100); p.render.bitDepth = it.i("bitDepth", 16) }
        val tracks = m["tracks"] as? List<*>
        p.tracks.clear()
        if (tracks != null) {
            for (x in tracks) (x as? Map<*, *>)?.let { p.tracks.add(readTrack(p, it)) }
        } else {
            // version 1: a single track stored at the top level
            val t = readTrack(p, m)
            t.name = "Faixa 1"
            t.volume = m.d("trackVolume", 0.0)
            p.tracks.add(t)
        }
        if (p.tracks.isEmpty()) p.tracks.add(Track(p.newId(), "Faixa 1"))
        p.ensureIds()
        p.tracks.forEach { it.sortNotes() }
        return p
    }

    private fun readTrack(p: Project, m: Map<*, *>): Track {
        val t = Track(m.l("id", -1L), m.s("name") ?: "Faixa")
        t.voicebankId = m.s("voicebankId"); t.phonemizerId = m.s("phonemizerId")
        t.audioFile = m.s("audioFile"); t.audioOffset = m.i("audioOffset", 0)
        t.volume = m.d("volume", 0.0); t.mute = m.b("mute", false); t.solo = m.b("solo", false)
        t.color = m.i("color", 0); t.defaultVelocity = m.d("defaultVelocity", 100.0)
        (m["curves"] as? List<*>)?.forEach { c ->
            val cm = c as? Map<*, *> ?: return@forEach
            val curve = when (cm.s("abbr")) { "pitd" -> t.pitd; "dyn" -> t.dyn; else -> null } ?: return@forEach
            curve.xs.clear(); curve.ys.clear()
            (cm["xs"] as? List<*>)?.forEach { curve.xs.add((it as Number).toInt()) }
            (cm["ys"] as? List<*>)?.forEach { curve.ys.add((it as Number).toDouble()) }
        }
        (m["notes"] as? List<*>)?.forEach { x -> (x as? Map<*, *>)?.let { t.notes.add(readNote(p, it)) } }
        if (t.id < 0) t.id = p.newId()
        return t
    }

    private fun readNote(p: Project, nm: Map<*, *>): Note {
        val n = Note(nm.l("id", p.newId()), nm.i("position", 0), nm.i("duration", 480), nm.i("tone", 60), nm.s("lyric") ?: "a")
        n.phoneticHint = nm.s("hint"); n.velocity = nm.d("velocity", 100.0); n.volume = nm.d("volume", 100.0)
        n.modulation = nm.d("modulation", 0.0); n.attack = nm.d("attack", 100.0); n.decay = nm.d("decay", 0.0)
        n.gender = nm.d("gender", 0.0); n.breathiness = nm.d("breathiness", 0.0); n.voiceColor = nm.s("voiceColor")
        n.pitchAuto = nm.b("pitchAuto", true)
        (nm["vibrato"] as? Map<*, *>)?.let { v ->
            n.vibrato = Vibrato(v.d("length", 0.0), v.d("period", 175.0), v.d("depth", 25.0), v.d("in", 10.0), v.d("out", 10.0),
                v.d("shift", 0.0), v.d("drift", 0.0), v.d("volLink", 0.0))
        }
        (nm["pitch"] as? List<*>)?.forEach { pt ->
            val l = pt as? List<*> ?: return@forEach
            n.pitchPoints.add(PitchPoint((l[0] as Number).toDouble(), (l[1] as Number).toDouble(),
                runCatching { MusicMath.Shape.valueOf((l.getOrNull(2) as? String ?: "io").uppercase()) }.getOrDefault(MusicMath.Shape.IO)))
        }
        (nm["phonemeOverrides"] as? List<*>)?.forEach { o ->
            val om = o as? Map<*, *> ?: return@forEach
            n.overrides.add(PhonemeOverride(om.i("index", 0), om.s("phoneme"), (om["offset"] as? Number)?.toInt(),
                (om["preutterDelta"] as? Number)?.toDouble(), (om["overlapDelta"] as? Number)?.toDouble()))
        }
        return n
    }

    fun save(p: Project, file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(toJson(p), Charsets.UTF_8)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) { tmp.copyTo(file, true); tmp.delete() } }
    }

    fun load(file: File): Project = fromJson(file.readText(Charsets.UTF_8))
}

/** UTAU .ust importer (Shift_JIS or UTF-8). Rests ("R") become gaps. */
object UstImporter {
    fun import(bytes: ByteArray): Project {
        val text = TextDecoding.decode(bytes)
        val p = Project()
        var section = ""
        var pos = 0
        var cur = HashMap<String, String>()
        val notes = ArrayList<Pair<Int, Map<String, String>>>()
        fun flush() {
            if (section.startsWith("#") && section.drop(1).all { it.isDigit() } && section.length > 1) {
                val len = cur["Length"]?.toDoubleOrNull()?.toInt() ?: 0
                notes.add(pos to HashMap(cur))
                pos += len
            } else if (section == "#SETTING") {
                cur["Tempo"]?.replace(',', '.')?.toDoubleOrNull()?.let { p.bpm = it }
                cur["ProjectName"]?.let { if (it.isNotBlank()) p.name = it }
            }
            cur = HashMap()
        }
        for (raw in TextDecoding.lines(text)) {
            val line = raw.trim()
            if (line.startsWith("[") && line.endsWith("]")) { flush(); section = line.substring(1, line.length - 1); continue }
            val kv = line.split('=', limit = 2)
            if (kv.size == 2) cur[kv[0].trim()] = kv[1]
        }
        flush()
        for ((start, m) in notes) {
            val lyric = m["Lyric"]?.trim() ?: continue
            val len = m["Length"]?.toDoubleOrNull()?.toInt() ?: continue
            if (lyric.isEmpty() || lyric == "R" || lyric == "r" || len <= 0) continue
            val tone = m["NoteNum"]?.toIntOrNull() ?: 60
            m["Tempo"]?.replace(',', '.')?.toDoubleOrNull()?.let { if (p.tracks[0].notes.isEmpty()) p.bpm = it }
            val n = Note(p.newId(), start, len, tone, lyric)
            m["Velocity"]?.toDoubleOrNull()?.let { n.velocity = it }
            m["Intensity"]?.toDoubleOrNull()?.let { n.volume = it }
            m["Modulation"]?.toDoubleOrNull()?.let { n.modulation = it }
            m["VBR"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.let { v ->
                if (v.size >= 7) n.vibrato = Vibrato(v[0], v[1], v[2], v[3], v[4], v[5], v[6])
            }
            // Mode2 pitch: PBS (start ms[;y]), PBW (widths), PBY (heights, tenths of semitone)
            val pbs = m["PBS"]; val pbw = m["PBW"]
            if (pbs != null && pbw != null) {
                val sParts = pbs.split(';', ',').mapNotNull { it.trim().toDoubleOrNull() }
                val widths = pbw.split(',').map { it.trim().toDoubleOrNull() ?: 0.0 }
                val ys = (m["PBY"] ?: "").split(',').map { it.trim().toDoubleOrNull() ?: 0.0 }
                if (sParts.isNotEmpty()) {
                    var x = sParts[0]
                    n.pitchPoints.add(PitchPoint(x, sParts.getOrElse(1) { 0.0 }))
                    for (k in widths.indices) {
                        x += widths[k]
                        n.pitchPoints.add(PitchPoint(x, ys.getOrElse(k) { 0.0 }))
                    }
                    n.pitchAuto = false
                }
            }
            // Mode1 pitch: PitchBend = cents every 5 ticks from PBStart (ms, relative to the note start)
            val pb = m["PitchBend"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }
            if (pb != null && pb.isNotEmpty() && pbs == null) {
                val startMs = m["PBStart"]?.toDoubleOrNull() ?: 0.0
                val startTick = start + Math.round(startMs / (60000.0 / p.bpm / 480)).toInt()
                for ((k, c) in pb.withIndex()) if (c != 0.0) p.tracks[0].pitd.set(startTick + k * 5, c, startTick + k * 5, c)
            }
            p.tracks[0].notes.add(n)
        }
        p.tracks[0].sortNotes()
        return p
    }
}

/** OpenUtau .ustx importer (YAML): tempo, time signature, notes of voice parts (lyric, tone, vibrato, pitch). */
object UstxImporter {
    fun import(text: String): Project {
        val root = Yaml(LoaderOptions().apply { codePointLimit = 64 * 1024 * 1024 }).load<Any?>(text) as? Map<*, *>
            ?: throw IOException("USTX inválido")
        val p = Project()
        (root["name"] as? String)?.let { p.name = it }
        (root["bpm"] as? Number)?.let { p.bpm = it.toDouble() }
        ((root["tempos"] as? List<*>)?.firstOrNull() as? Map<*, *>)?.let { (it["bpm"] as? Number)?.let { b -> p.bpm = b.toDouble() } }
        ((root["time_signatures"] as? List<*>)?.firstOrNull() as? Map<*, *>)?.let {
            p.beatPerBar = (it["beat_per_bar"] as? Number)?.toInt() ?: 4; p.beatUnit = (it["beat_unit"] as? Number)?.toInt() ?: 4
        }
        (root["beat_per_bar"] as? Number)?.let { p.beatPerBar = it.toInt() }
        (root["beat_unit"] as? Number)?.let { p.beatUnit = it.toInt() }
        val res = (root["resolution"] as? Number)?.toInt() ?: 480
        fun t(v: Int) = v * 480 / res
        val parts = root["voice_parts"] as? List<*> ?: emptyList<Any>()
        val ustxTracks = root["tracks"] as? List<*>
        val byNo = HashMap<Int, Track>()
        p.tracks.clear()
        fun trackFor(no: Int): Track = byNo.getOrPut(no) {
            val t = p.addTrack("Faixa ${no + 1}")
            ((ustxTracks?.getOrNull(no) as? Map<*, *>)?.get("track_name") as? String)?.takeIf { it.isNotBlank() }?.let { t.name = it }
            t
        }
        for (part in parts) {
            val pm = part as? Map<*, *> ?: continue
            val track = trackFor((pm["track_no"] as? Number)?.toInt() ?: 0)
            val partPos = (pm["position"] as? Number)?.toInt() ?: 0
            (pm["curves"] as? List<*>)?.forEach { c ->
                val cm = c as? Map<*, *> ?: return@forEach
                if (cm["abbr"] != "pitd") return@forEach
                val xs = (cm["xs"] as? List<*>)?.map { (it as Number).toInt() } ?: return@forEach
                val ys = (cm["ys"] as? List<*>)?.map { (it as Number).toDouble() } ?: return@forEach
                for (k in 0 until minOf(xs.size, ys.size) - 1) track.pitd.set(t(partPos + xs[k]), ys[k], t(partPos + xs[k + 1]), ys[k + 1])
            }
            for (nn in pm["notes"] as? List<*> ?: emptyList<Any>()) {
                val nm = nn as? Map<*, *> ?: continue
                val n = Note(p.newId(), t(partPos + ((nm["position"] as? Number)?.toInt() ?: 0)), t((nm["duration"] as? Number)?.toInt() ?: 480),
                    (nm["tone"] as? Number)?.toInt() ?: 60, nm["lyric"]?.toString() ?: "a")
                (nm["vibrato"] as? Map<*, *>)?.let { v ->
                    fun g(k: String, d: Double) = (v[k] as? Number)?.toDouble() ?: d
                    n.vibrato = Vibrato(g("length", 0.0), g("period", 175.0), g("depth", 25.0), g("in", 10.0), g("out", 10.0), g("shift", 0.0), g("drift", 0.0), g("vol_link", 0.0))
                }
                ((nm["pitch"] as? Map<*, *>)?.get("data") as? List<*>)?.forEach { d ->
                    val dm = d as? Map<*, *> ?: return@forEach
                    val shape = when (dm["shape"]?.toString()) { "l" -> MusicMath.Shape.L; "i" -> MusicMath.Shape.I; "o" -> MusicMath.Shape.O; else -> MusicMath.Shape.IO }
                    n.pitchPoints.add(PitchPoint((dm["x"] as? Number)?.toDouble() ?: 0.0, (dm["y"] as? Number)?.toDouble() ?: 0.0, shape))
                }
                if (n.pitchPoints.isNotEmpty()) n.pitchAuto = false
                (nm["phoneme_overrides"] as? List<*>)?.forEach { o ->
                    val om = o as? Map<*, *> ?: return@forEach
                    n.overrides.add(PhonemeOverride((om["index"] as? Number)?.toInt() ?: 0, om["phoneme"] as? String, (om["offset"] as? Number)?.toInt(),
                        (om["preutter_delta"] as? Number)?.toDouble(), (om["overlap_delta"] as? Number)?.toDouble()))
                }
                track.notes.add(n)
            }
        }
        if (p.tracks.isEmpty()) p.addTrack("Faixa 1")
        p.tracks.sortBy { t -> byNo.entries.firstOrNull { it.value === t }?.key ?: 0 }
        p.tracks.forEach { it.sortNotes() }
        return p
    }
}

/** Standard MIDI File importer: first track with notes, monophonic, tempo and lyric meta events. */
object MidiImporter {
    fun import(bytes: ByteArray, defaultLyric: String = "ら"): Project {
        var pos = 0
        fun u8() = bytes[pos++].toInt() and 0xff
        fun u16() = (u8() shl 8) or u8()
        fun u32() = (u16() shl 16) or u16()
        fun vlq(): Int { var v = 0; while (true) { val b = u8(); v = (v shl 7) or (b and 0x7f); if (b and 0x80 == 0) return v } }
        if (bytes.size < 14 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "MThd") throw IOException("Arquivo MIDI inválido")
        pos = 4; val hl = u32(); u16(); val ntracks = u16(); val division = u16(); pos = 8 + hl
        if (division and 0x8000 != 0) throw IOException("MIDI com divisão SMPTE não suportado")
        val p = Project()
        class N(val start: Int, var end: Int, val tone: Int, var lyric: String?)
        val tracks = ArrayList<MutableList<N>>()
        var tempoSet = false
        repeat(ntracks) {
            if (pos + 8 > bytes.size) return@repeat
            val id = String(bytes, pos, 4, Charsets.ISO_8859_1); pos += 4
            val len = u32(); val end = pos + len
            val notes = ArrayList<N>()
            if (id == "MTrk") {
                var tick = 0; var status = 0
                val open = HashMap<Int, N>()
                var pendingLyric: String? = null
                while (pos < end) {
                    tick += vlq()
                    var b = u8()
                    if (b < 0x80) { pos--; b = status } else status = b
                    when {
                        b == 0xFF -> {
                            val type = u8(); val l = vlq()
                            val data = bytes.copyOfRange(pos, pos + l); pos += l
                            when (type) {
                                0x51 -> if (!tempoSet && l == 3) { val us = ((data[0].toInt() and 0xff) shl 16) or ((data[1].toInt() and 0xff) shl 8) or (data[2].toInt() and 0xff); p.bpm = 60000000.0 / us; tempoSet = true }
                                0x58 -> if (l >= 2) { p.beatPerBar = data[0].toInt(); p.beatUnit = 1 shl data[1].toInt() }
                                0x05 -> pendingLyric = TextDecoding.decode(data).trim()
                            }
                            if (type == 0x2F) pos = end
                        }
                        b == 0xF0 || b == 0xF7 -> { val l = vlq(); pos += l }
                        else -> {
                            val cmd = b and 0xF0
                            val d1 = u8(); val d2 = if (cmd == 0xC0 || cmd == 0xD0) 0 else u8()
                            val t = tick.toLong() * 480 / division
                            if (cmd == 0x90 && d2 > 0) {
                                open[d1]?.let { it.end = t.toInt() }
                                val n = N(t.toInt(), t.toInt(), d1, pendingLyric); pendingLyric = null
                                open[d1] = n; notes.add(n)
                            } else if (cmd == 0x80 || (cmd == 0x90 && d2 == 0)) {
                                open.remove(d1)?.let { it.end = t.toInt() }
                            }
                        }
                    }
                }
            }
            pos = end
            if (notes.isNotEmpty()) tracks.add(notes)
        }
        if (tracks.isEmpty()) return p
        p.tracks.clear()
        for (track in tracks) {
            val t = p.addTrack("Faixa ${p.tracks.size + 1}")
            track.sortBy { it.start }
            for (i in track.indices) {
                val n = track[i]
                val next = track.getOrNull(i + 1)
                var e = n.end
                if (next != null && next.start < e) e = next.start
                if (e - n.start < 15) continue
                if (t.notes.isNotEmpty() && t.notes.last().position == n.start) continue
                t.notes.add(Note(p.newId(), n.start, e - n.start, n.tone, n.lyric?.takeIf { it.isNotEmpty() } ?: defaultLyric))
            }
        }
        return p
    }
}


/**
 * VOCALOID 3/4 project (.vsqx) importer: tempo, time signature, tracks, notes (lyric, key, length) and the
 * pitch bend controllers PIT/PBS (stored as the track's pitch deviation curve, cents = PIT * PBS * 100 / 8192).
 * Positions are made relative to the end of the pre-measures, as VOCALOID shows them. WAV parts are not imported
 * (the referenced audio file is not inside the .vsqx).
 */
object VsqxImporter {
    fun import(bytes: ByteArray): Project {
        val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        dbf.isNamespaceAware = false
        val doc = dbf.newDocumentBuilder().parse(java.io.ByteArrayInputStream(bytes))
        val root = doc.documentElement
        val v4 = root.tagName.startsWith("vsq4")
        fun kids(e: org.w3c.dom.Element, name: String): List<org.w3c.dom.Element> {
            val out = ArrayList<org.w3c.dom.Element>(); var n = e.firstChild
            while (n != null) { if (n is org.w3c.dom.Element && n.tagName == name) out.add(n); n = n.nextSibling }
            return out
        }
        fun txt(e: org.w3c.dom.Element, vararg names: String): String? {
            for (nm in names) kids(e, nm).firstOrNull()?.let { return it.textContent.trim() }
            return null
        }
        fun int(e: org.w3c.dom.Element, vararg names: String) = txt(e, *names)?.toIntOrNull()
        val p = Project()
        val master = kids(root, "masterTrack").firstOrNull() ?: throw IOException("VSQX sem masterTrack")
        val res = int(master, "resolution") ?: 480
        fun tk(v: Int) = (v.toLong() * 480 / res).toInt()
        val ts = kids(master, "timeSig").firstOrNull()
        if (ts != null) { p.beatPerBar = int(ts, "nu", "nume") ?: 4; p.beatUnit = int(ts, "de", "denomi") ?: 4 }
        val pre = (int(master, "preMeasure") ?: 0) * p.ticksPerBar
        val tempos = kids(master, "tempo").map { (tk(int(it, "t", "posTick") ?: 0) - pre) to (int(it, "v", "bpm") ?: 12000) / 100.0 }
        tempos.lastOrNull { it.first <= 0 }?.let { p.bpm = it.second } ?: tempos.firstOrNull()?.let { p.bpm = it.second }
        p.name = "VSQX"
        p.tracks.clear()
        for (vt in kids(root, "vsTrack")) {
            val t = p.addTrack(txt(vt, "name", "trackName")?.ifBlank { null } ?: "Faixa ${p.tracks.size + 1}")
            val pit = java.util.TreeMap<Int, Int>(); val pbs = java.util.TreeMap<Int, Int>()
            for (part in kids(vt, "vsPart", "musicalPart".let { it })) {
                val partPos = tk(int(part, "t", "posTick") ?: 0) - pre
                for (n in kids(part, "note")) {
                    val pos = partPos + tk(int(n, "t", "posTick") ?: 0)
                    val dur = tk(int(n, "dur", "durTick") ?: 0)
                    if (dur <= 0) continue
                    val lyric = txt(n, "y", "lyric") ?: "a"
                    t.notes.add(Note(p.newId(), maxOf(0, pos), dur, int(n, "n", "noteNum") ?: 60, if (lyric == "-") "+" else lyric))
                }
                val ccs = if (v4) kids(part, "cc").map { c -> Triple(int(c, "t"), kids(c, "v").firstOrNull()?.getAttribute("id"), kids(c, "v").firstOrNull()?.textContent?.trim()?.toIntOrNull()) }
                else kids(part, "mCtrl").map { c -> val a = kids(c, "attr").firstOrNull(); Triple(int(c, "posTick"), a?.getAttribute("id"), a?.textContent?.trim()?.toIntOrNull()) }
                for ((ct, id, v) in ccs) {
                    if (ct == null || v == null) continue
                    val at = partPos + tk(ct)
                    when (id) { "P", "PIT" -> pit[at] = v; "S", "PBS" -> pbs[at] = v }
                }
            }
            t.sortNotes()
            // hold-type controllers -> dense 5-tick pitch deviation curve over non-zero regions
            val keys = (pit.keys + pbs.keys).toSortedSet().toList()
            for ((i, k) in keys.withIndex()) {
                val v = pit.floorEntry(k)?.value ?: 0
                val s = pbs.floorEntry(k)?.value ?: 2
                if (v == 0) continue
                val cents = v.toDouble() * s * 100.0 / 8192.0
                val end = keys.getOrNull(i + 1) ?: (k + 5)
                if (k >= 0) t.pitd.set(k, cents, maxOf(k, end - 5), cents) else if (end > 0) t.pitd.set(0, cents, end - 5, cents)
            }
        }
        if (p.tracks.isEmpty()) p.addTrack("Faixa 1")
        p.tracks.removeAll { it.notes.isEmpty() && p.tracks.size > 1 }
        return p
    }

    private fun kids(e: org.w3c.dom.Element, a: String, b: String): List<org.w3c.dom.Element> {
        val out = ArrayList<org.w3c.dom.Element>(); var n = e.firstChild
        while (n != null) { if (n is org.w3c.dom.Element && (n.tagName == a || n.tagName == b)) out.add(n); n = n.nextSibling }
        return out
    }
}
