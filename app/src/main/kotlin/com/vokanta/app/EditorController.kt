package com.vokanta.app

import com.vokanta.core.audio.CancellationToken
import com.vokanta.core.music.TimeAxis
import com.vokanta.core.phonemizer.PhoneticSystemDetector
import com.vokanta.core.phonemizer.PhonemizerRegistry
import com.vokanta.core.project.Note
import com.vokanta.core.project.Project
import com.vokanta.core.project.ProjectSerializer
import com.vokanta.core.project.Track
import com.vokanta.core.render.RenderEngine
import com.vokanta.core.render.RenderPlan
import com.vokanta.core.render.RenderPlanner
import com.vokanta.core.render.RenderResult
import com.vokanta.core.voicebank.Voicebank
import java.io.File

/**
 * Editor state + logic (UI-independent parts): project with several tracks, active track, selection,
 * undo/redo, phonemization and background rendering of the mix with cancellation and caching, autosave.
 * All public methods run on the UI thread.
 */
class EditorController(val app: AppState) {
    var project: Project = Project()
        private set
    var projectFile: File? = null
    var dirty = false
        private set
    var version = 0
        private set
    /** Id of the track being edited in the piano roll. */
    var activeTrackId: Long = project.tracks[0].id
        private set
    val track: Track get() = project.trackById(activeTrackId) ?: project.tracks[0]
    val trackIndex: Int get() = project.tracks.indexOf(track)
    val notes: ArrayList<Note> get() = track.notes

    val selection = LinkedHashSet<Long>()
    private val voicebanks = HashMap<Long, Voicebank?>()
    private val loading = HashSet<Long>()
    val voicebank: Voicebank? get() = voicebanks[track.id]
    fun voicebankOf(t: Track): Voicebank? = voicebanks[t.id]
    val voicebankLoading: Boolean get() = loading.isNotEmpty()

    private val plans = HashMap<Long, RenderPlan>()
    /** Plan (phonemes) of the active track. */
    val plan: RenderPlan? get() = plans[track.id]
    fun planOf(t: Track): RenderPlan? = plans[t.id]
    var pitchCurve: FloatArray? = null
        private set
    var pitchCurveStart = 0
        private set
    var audio: RenderResult? = null
        private set
    private var audioVersion = -1
    var renderProgress = 0f
        private set
    var rendering = false
        private set
    var renderError: String? = null
        private set
    var playheadTick = 0
    val player = AudioPlayer()
    var clipboard: List<Note> = emptyList()

    /** Undo/redo history: compressed compact-JSON snapshots, bounded by count and by memory. */
    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var pendingUndo: String? = null
    private val historyBudget = com.vokanta.core.render.RenderEngine.heapShare(16, 24)

    private class Snapshot(val data: ByteArray, val activeId: Long) {
        fun json(): String = java.util.zip.InflaterInputStream(data.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
        companion object {
            fun of(json: String, activeId: Long): Snapshot {
                val bos = java.io.ByteArrayOutputStream(json.length / 8 + 64)
                java.util.zip.DeflaterOutputStream(bos, java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED)).use { it.write(json.toByteArray(Charsets.UTF_8)) }
                return Snapshot(bos.toByteArray(), activeId)
            }
        }
    }

    private fun trimHistory() {
        while (undoStack.size > 200) undoStack.removeFirst()
        var used = undoStack.sumOf { it.data.size.toLong() } + redoStack.sumOf { it.data.size.toLong() }
        while (used > historyBudget && undoStack.size > 1) used -= undoStack.removeFirst().data.size
    }
    private var renderToken: CancellationToken? = null
    private var planRunnable: Runnable? = null

    interface Listener {
        fun onProjectChanged() {}
        fun onSelectionChanged() {}
        fun onPlanReady() {}
        fun onRenderState() {}
        fun onVoiceChanged() {}
        fun onTracksChanged() {}
        fun onMessage(msg: String) {}
    }
    val listeners = ArrayList<Listener>()

    private fun notifyProject() { listeners.toList().forEach { it.onProjectChanged() } }
    fun notifySelection() { listeners.toList().forEach { it.onSelectionChanged() } }
    private fun notifyRender() { listeners.toList().forEach { it.onRenderState() } }
    private fun notifyTracks() { listeners.toList().forEach { it.onTracksChanged() } }
    private fun notifyVoice() { listeners.toList().forEach { it.onVoiceChanged() } }
    private fun message(m: String) { listeners.toList().forEach { it.onMessage(m) } }

    // ---------------- project lifecycle ----------------
    /** Replaces the core's default (Portuguese) project/track names with the app language. */
    private fun localizeDefaultNames(p: Project) {
        if (p.name == "Novo projeto") p.name = t("new_project")
        val re = Regex("^Faixa (\\d+)$")
        for (tr in p.tracks) re.find(tr.name)?.let { tr.name = I18n.f("track_name", it.groupValues[1].toInt()) }
    }

    fun load(p: Project, file: File?) {
        localizeDefaultNames(p)
        player.stop()
        renderToken?.cancel()
        project = p; projectFile = file; dirty = false
        activeTrackId = p.tracks[0].id
        selection.clear(); undoStack.clear(); redoStack.clear(); pendingUndo = null
        audio = null; audioVersion = -1; plans.clear(); voicebanks.clear(); playheadTick = 0; pitchCurve = null
        version++
        for (t in p.tracks) {
            val id = t.voicebankId ?: app.lastVoicebank.takeIf { p.tracks.size == 1 }
            if (id != null && File(app.libraryDir, id).isDirectory) loadVoice(t, id, keepPhonemizer = t.phonemizerId != null)
        }
        notifyTracks(); notifyVoice(); notifyProject(); notifySelection(); schedulePlan(0)
    }

    fun newProject() {
        val p = Project()
        p.tracks[0].voicebankId = voicebank?.id ?: app.lastVoicebank
        p.tracks[0].phonemizerId = track.phonemizerId.takeIf { voicebank != null }
        load(p, null)
    }

    fun save(file: File? = projectFile): File {
        val f = file ?: uniqueProjectFile(project.name)
        app.saveProject(project, f)
        projectFile = f; dirty = false
        app.autosaveFile.delete()
        notifyProject()
        return f
    }

    private fun uniqueProjectFile(name: String): File {
        val base = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "projeto" }
        var f = File(app.projectsDir, "$base.vokanta"); var i = 2
        while (f.exists()) { f = File(app.projectsDir, "$base ($i).vokanta"); i++ }
        return f
    }

    fun autosave() {
        if (!dirty) return
        val json = ProjectSerializer.toJson(project)
        val meta = projectFile?.path ?: ""
        app.io.execute {
            try {
                File(app.autosaveFile.path + ".tmp").writeText(json)
                File(app.autosaveFile.path + ".tmp").renameTo(app.autosaveFile)
                File(app.autosaveFile.path + ".meta").writeText(meta)
            } catch (e: Throwable) { }
        }
    }

    // ---------------- editing ----------------
    /** Call before modifying the project; the snapshot is pushed to the undo stack on [commit]. */
    fun beginEdit() { if (pendingUndo == null) pendingUndo = ProjectSerializer.toCompactJson(project) }

    fun commit(replan: Boolean = true) {
        val snap = pendingUndo
        if (snap != null) {
            redoStack.clear(); pendingUndo = null
            undoStack.addLast(Snapshot.of(snap, activeTrackId)); trimHistory()
        }
        project.tracks.forEach { it.sortNotes() }
        dirty = true; version++
        notifyProject()
        if (replan) schedulePlan()
    }

    fun cancelEdit() { pendingUndo = null }

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(Snapshot.of(ProjectSerializer.toCompactJson(project), activeTrackId))
        restore(s)
    }

    fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(Snapshot.of(ProjectSerializer.toCompactJson(project), activeTrackId)); trimHistory()
        restore(s)
    }

    private fun restore(state: Snapshot) {
        val p = ProjectSerializer.fromJson(state.json())
        val oldBanks = project.tracks.associate { it.id to it.voicebankId }
        project = p
        if (p.trackById(state.activeId) != null) activeTrackId = state.activeId
        else if (p.trackById(activeTrackId) == null) activeTrackId = p.tracks[0].id
        // voices: keep loaded ones, reload changed ones
        voicebanks.keys.retainAll(p.tracks.map { it.id }.toSet())
        for (t in p.tracks) {
            val id = t.voicebankId
            if (id != null && (oldBanks[t.id] != id || voicebanks[t.id] == null)) loadVoice(t, id, keepPhonemizer = true)
            if (id == null) voicebanks.remove(t.id)
        }
        selection.retainAll(track.notes.map { it.id }.toSet())
        dirty = true; version++
        notifyTracks(); notifyVoice(); notifyProject(); notifySelection(); schedulePlan()
    }

    fun selectedNotes(): List<Note> = track.notes.filter { it.id in selection }

    fun select(ids: Collection<Long>, add: Boolean = false) {
        if (!add) selection.clear()
        selection.addAll(ids); notifySelection()
    }

    fun clearSelection() { if (selection.isNotEmpty()) { selection.clear(); notifySelection() } }

    fun deleteSelected() {
        if (selection.isEmpty()) return
        beginEdit()
        track.notes.removeAll { it.id in selection }
        selection.clear(); commit(); notifySelection()
    }

    fun copySelected() { clipboard = selectedNotes().map { it.copy() } }

    fun paste(atTick: Int) {
        if (clipboard.isEmpty()) return
        beginEdit()
        val start = clipboard.minOf { it.position }
        val ids = ArrayList<Long>()
        for (n in clipboard) {
            val c = n.copy(project.newId()); c.position = n.position - start + atTick
            track.notes.add(c); ids.add(c.id)
        }
        commit(); select(ids)
    }

    /** Assigns lyrics to a note and the following ones from a space separated list. */
    fun setLyrics(first: Note, text: String) {
        val parts = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        beginEdit()
        val ordered = track.notes.sortedBy { it.position }
        val startIdx = ordered.indexOfFirst { it.id == first.id }
        for ((k, s) in parts.withIndex()) ordered.getOrNull(startIdx + k)?.lyric = s
        commit()
    }

    fun addNote(position: Int, duration: Int, tone: Int, lyric: String): Note = project.addNote(track, position, duration, tone, lyric)

    fun setBpm(bpm: Double) { beginEdit(); project.bpm = bpm.coerceIn(20.0, 400.0); commit() }
    fun setMeter(beats: Int, unit: Int) { beginEdit(); project.beatPerBar = beats.coerceIn(1, 32); project.beatUnit = unit; commit(false) }
    fun rename(name: String) { project.name = name.ifBlank { project.name }; dirty = true; notifyProject() }

    // ---------------- tracks ----------------
    fun selectTrack(t: Track) {
        if (t.id == activeTrackId) return
        activeTrackId = t.id
        selection.clear()
        pitchCurve = null
        notifyTracks(); notifyVoice(); notifySelection(); notifyProject()
        schedulePlan(0)
    }

    /** Adds a track that sings with the active track's voice (it can be changed afterwards). */
    fun addTrack(): Track {
        beginEdit()
        val src = track
        val t = project.addTrack(I18n.f("track_name", project.tracks.size + 1))
        t.voicebankId = src.voicebankId; t.phonemizerId = src.phonemizerId
        voicebanks[t.id] = voicebanks[src.id]
        commit()
        selectTrack(t)
        notifyTracks()
        return t
    }

    /** Adds an audio (WAV) track playing [file] from the start of the song. */
    fun addAudioTrack(file: File, name: String) {
        beginEdit()
        val t = project.addTrack(name)
        t.audioFile = file.path
        commit(); notifyTracks()
    }

    fun duplicateTrack(src: Track) {
        beginEdit()
        val t = project.addTrack(src.name + " (2)")
        t.voicebankId = src.voicebankId; t.phonemizerId = src.phonemizerId; t.volume = src.volume
        src.notes.forEach { t.notes.add(it.copy(project.newId())) }
        t.pitd.copyFrom(src.pitd); t.dyn.copyFrom(src.dyn)
        project.tracks.remove(t); project.tracks.add(project.tracks.indexOf(src) + 1, t)
        voicebanks[t.id] = voicebanks[src.id]
        commit(); selectTrack(t); notifyTracks()
    }

    fun deleteTrack(t: Track) {
        if (project.tracks.size <= 1) return
        beginEdit()
        val idx = project.tracks.indexOf(t)
        project.tracks.remove(t)
        voicebanks.remove(t.id); plans.remove(t.id)
        if (activeTrackId == t.id) { activeTrackId = project.tracks[(idx - 1).coerceAtLeast(0)].id; selection.clear() }
        commit(); notifyTracks(); notifyVoice(); notifySelection()
    }

    fun moveTrack(t: Track, delta: Int) {
        val i = project.tracks.indexOf(t); val j = i + delta
        if (i < 0 || j < 0 || j >= project.tracks.size) return
        beginEdit()
        project.tracks.removeAt(i); project.tracks.add(j, t)
        commit(false); notifyTracks()
    }

    fun renameTrack(t: Track, name: String) {
        if (name.isBlank() || name == t.name) return
        beginEdit(); t.name = name.trim(); commit(false); notifyTracks()
    }

    fun setTrackMute(t: Track, v: Boolean) { beginEdit(); t.mute = v; if (v) t.solo = false; commit(); notifyTracks() }
    fun setTrackSolo(t: Track, v: Boolean) { beginEdit(); t.solo = v; if (v) t.mute = false; commit(); notifyTracks() }
    fun setTrackVolume(t: Track, db: Double, commitNow: Boolean) {
        if (commitNow) { beginEdit(); t.volume = db; commit(); notifyTracks() } else t.volume = db
    }

    // ---------------- voice ----------------
    fun setVoicebank(id: String, keepPhonemizer: Boolean = false) {
        val t = track
        if (t.voicebankId != id) { beginEdit(); t.voicebankId = id; commit(false) }
        loadVoice(t, id, keepPhonemizer)
    }

    private fun loadVoice(t: Track, id: String, keepPhonemizer: Boolean) {
        loading.add(t.id)
        notifyVoice()
        app.io.execute {
            val vb = try { app.loadVoicebank(id) } catch (e: Throwable) { null }
            app.runOnMain {
                loading.remove(t.id)
                val cur = project.trackById(t.id)
                if (cur == null) { notifyVoice(); return@runOnMain }
                voicebanks[cur.id] = vb
                if (vb != null) {
                    app.lastVoicebank = id
                    if (cur.voicebankId != id) { cur.voicebankId = id; dirty = true }
                    if (!keepPhonemizer || cur.phonemizerId == null) cur.phonemizerId = PhoneticSystemDetector.analyze(vb).phonemizerId
                } else message(t("open_failed") + ": " + id)
                notifyVoice(); notifyTracks()
                version++; schedulePlan(0)
            }
        }
    }

    fun setPhonemizer(id: String) {
        beginEdit(); track.phonemizerId = id; commit()
        notifyVoice(); notifyTracks()
    }

    // ---------------- planning & rendering ----------------
    fun schedulePlan(delayMs: Long = 250) {
        planRunnable?.let { app.main.removeCallbacks(it) }
        val r = Runnable { runPlan() }
        planRunnable = r
        app.main.postDelayed(r, delayMs)
    }

    /** A copy of the project for the render thread: serialized on the UI thread, parsed on first use (render thread). */
    private class Job(json: String, val banks: Map<Long, Voicebank?>, val activeId: Long) {
        val snapshot: Project by lazy { ProjectSerializer.fromJson(json) }
    }

    private fun snapshot() = Job(ProjectSerializer.toCompactJson(project), HashMap(voicebanks), activeTrackId)

    private fun planAll(job: Job): List<RenderPlan> = job.snapshot.tracks.mapNotNull { t ->
        val vb = job.banks[t.id] ?: return@mapNotNull null
        if (t.notes.isEmpty()) return@mapNotNull null
        try { RenderPlanner.plan(job.snapshot, t, vb, PhonemizerRegistry.create(t.phonemizerId)) } catch (e: Throwable) { null }
    }

    private fun runPlan() {
        val job = snapshot()
        val v = version
        val auto = app.autoRender
        renderToken?.cancel()
        val token = CancellationToken()
        renderToken = token
        app.renderHandler.post {
            if (token.cancelled) return@post
            try { planAndRender(job, v, auto, token) } catch (e: Throwable) {
                app.runOnMain { rendering = false; renderError = t("render_error") + ": " + (e.message ?: e.javaClass.simpleName); notifyRender() }
            }
        }
    }

    private fun planAndRender(job: Job, v: Int, auto: Boolean, token: CancellationToken) {
        run {
            val endTick = job.snapshot.endTick + 1920
            val axis = TimeAxis(job.snapshot.bpm)
            val active = job.snapshot.trackById(job.activeId) ?: job.snapshot.tracks[0]
            val pitch = try { RenderEngine.computePitch(active, axis, -480, endTick) } catch (e: Throwable) { null }
            val pls = planAll(job)
            app.runOnMain {
                if (v != version) return@runOnMain
                plans.clear(); pls.forEach { plans[it.track.id] = it }
                pitchCurve = pitch; pitchCurveStart = -480
                listeners.toList().forEach { it.onPlanReady() }
            }
            if ((pls.isNotEmpty() || job.snapshot.tracks.any { it.isAudio }) && auto && !token.cancelled) doRender(job.snapshot, pls, v, token, null)
        }
    }

    private fun doRender(proj: Project, pls: List<RenderPlan>, v: Int, token: CancellationToken, then: ((RenderResult?) -> Unit)?) {
        // the previous mix is outdated: let it be collected before the new one is allocated
        app.runOnMain { rendering = true; renderProgress = 0f; renderError = null; if (audioVersion != v) audio = null; notifyRender() }
        try {
            var shown = 0f
            val res = com.vokanta.core.render.AudioTracks.mix(proj, app.engine.renderProject(pls, token) { p ->
                if (p - shown >= 0.01f || p >= 1f) { shown = p; app.runOnMain { renderProgress = p; notifyRender() } }
            })
            app.runOnMain {
                if (v == version || then != null) { audio = res; audioVersion = v }
                rendering = false; renderProgress = 1f
                renderError = if (res.errors.isNotEmpty()) "${res.errors.size} ${t("missing_samples")}" else null
                notifyRender(); then?.invoke(res)
            }
        } catch (e: java.util.concurrent.CancellationException) {
            app.runOnMain { if (renderToken === token || renderToken?.cancelled != false) { rendering = false; notifyRender() } }
        } catch (e: Throwable) {
            app.runOnMain { rendering = false; renderError = t("render_error") + ": " + (e.message ?: e.javaClass.simpleName); notifyRender(); then?.invoke(null) }
        }
    }

    /** Ensures audio of the full mix for the current version is available, rendering if needed. */
    fun withAudio(then: (RenderResult?) -> Unit) {
        val a = audio
        if (a != null && audioVersion == version) { then(a); return }
        val hasAudio = project.tracks.any { it.isAudio }
        if (!hasAudio && project.tracks.none { voicebanks[it.id] != null }) { message(t("need_voice")); then(null); return }
        if (!hasAudio && project.tracks.all { it.notes.isEmpty() }) { message(t("nothing_to_render")); then(null); return }
        val job = snapshot()
        val v = version
        renderToken?.cancel()
        val token = CancellationToken(); renderToken = token
        app.renderHandler.post {
            try {
                val pls = planAll(job)
                if (pls.isEmpty() && !hasAudio) { app.runOnMain { then(null) }; return@post }
                doRender(job.snapshot, pls, v, token, then)
            } catch (e: Throwable) {
                app.runOnMain { rendering = false; renderError = t("render_error") + ": " + (e.message ?: e.javaClass.simpleName); notifyRender(); then(null) }
            }
        }
    }

    fun cancelRender() { renderToken?.cancel(); rendering = false; notifyRender() }

    fun msAtTick(tick: Int) = TimeAxis(project.bpm).tickPosToMsPos(tick)
    fun tickAtMs(ms: Double) = TimeAxis(project.bpm).msPosToTickPos(ms)

    fun play(onlyNotes: Set<Long>? = null) {
        if (player.playing) { player.stop(); notifyRender(); return }
        if (onlyNotes != null) { previewNotes(onlyNotes); return }
        withAudio { res ->
            if (res == null || res.samples.isEmpty()) return@withAudio
            val from = msAtTick(playheadTick)
            val start = if (from >= res.startMs + res.samples.size / 44.1 - 10) res.startMs else maxOf(from, res.startMs)
            player.play(res.samples, res.startMs, start)
            notifyRender()
        }
    }

    fun stop() { player.stop(); notifyRender() }

    /** Renders and plays only the given notes of the active track (note preview / play selection). */
    fun previewNotes(ids: Set<Long>) {
        val vb = voicebank ?: run { message(t("need_voice")); return }
        val job = snapshot()
        app.renderHandler.post {
            try {
                val t = job.snapshot.trackById(job.activeId) ?: return@post
                val pl = RenderPlanner.plan(job.snapshot, t, vb, PhonemizerRegistry.create(t.phonemizerId))
                val res = app.engine.render(pl, null, ids)
                if (res.samples.isNotEmpty()) app.runOnMain { player.play(res.samples, res.startMs, res.startMs); notifyRender() }
            } catch (e: Throwable) { }
        }
    }
}
