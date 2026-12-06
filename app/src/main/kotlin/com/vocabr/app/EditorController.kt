package com.vocabr.app

import com.vocabr.core.audio.CancellationToken
import com.vocabr.core.music.TimeAxis
import com.vocabr.core.phonemizer.PhoneticSystemDetector
import com.vocabr.core.phonemizer.PhonemizerRegistry
import com.vocabr.core.project.Note
import com.vocabr.core.project.Project
import com.vocabr.core.project.ProjectSerializer
import com.vocabr.core.render.RenderEngine
import com.vocabr.core.render.RenderPlan
import com.vocabr.core.render.RenderPlanner
import com.vocabr.core.render.RenderResult
import com.vocabr.core.voicebank.Voicebank
import java.io.File

/**
 * Editor state + logic (UI-independent parts): project, selection, undo/redo, phonemization and
 * background rendering with cancellation and caching, autosave. All public methods run on the UI thread.
 */
class EditorController(val app: AppState) {
    var project: Project = Project()
        private set
    var projectFile: File? = null
    var dirty = false
        private set
    var version = 0
        private set
    val selection = LinkedHashSet<Long>()
    var voicebank: Voicebank? = null
        private set
    var voicebankLoading = false
        private set
    var plan: RenderPlan? = null
        private set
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

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var pendingUndo: String? = null
    private var renderToken: CancellationToken? = null
    private var planRunnable: Runnable? = null

    interface Listener {
        fun onProjectChanged() {}
        fun onSelectionChanged() {}
        fun onPlanReady() {}
        fun onRenderState() {}
        fun onVoiceChanged() {}
        fun onMessage(msg: String) {}
    }
    val listeners = ArrayList<Listener>()

    private fun notifyProject() { listeners.forEach { it.onProjectChanged() } }
    fun notifySelection() { listeners.forEach { it.onSelectionChanged() } }
    private fun notifyRender() { listeners.forEach { it.onRenderState() } }
    private fun message(m: String) { listeners.forEach { it.onMessage(m) } }

    // ---------------- project lifecycle ----------------
    fun load(p: Project, file: File?) {
        player.stop()
        renderToken?.cancel()
        project = p; projectFile = file; dirty = false
        selection.clear(); undoStack.clear(); redoStack.clear(); pendingUndo = null
        audio = null; audioVersion = -1; plan = null; playheadTick = 0
        version++
        val vbId = p.voicebankId ?: app.lastVoicebank
        if (vbId != null && File(app.libraryDir, vbId).isDirectory) setVoicebank(vbId, keepPhonemizer = p.phonemizerId != null)
        else { voicebank = null; listeners.forEach { it.onVoiceChanged() } }
        notifyProject(); notifySelection(); schedulePlan(0)
    }

    fun newProject() {
        val p = Project()
        p.voicebankId = voicebank?.id ?: app.lastVoicebank
        p.phonemizerId = project.phonemizerId.takeIf { voicebank != null }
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
        var f = File(app.projectsDir, "$base.vocabr"); var i = 2
        while (f.exists()) { f = File(app.projectsDir, "$base ($i).vocabr"); i++ }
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
            } catch (e: Exception) { }
        }
    }

    // ---------------- editing ----------------
    /** Call before modifying the project; the snapshot is pushed to the undo stack on [commit]. */
    fun beginEdit() { if (pendingUndo == null) pendingUndo = ProjectSerializer.toJson(project) }

    fun commit(replan: Boolean = true) {
        val snap = pendingUndo
        if (snap != null) {
            undoStack.addLast(snap); if (undoStack.size > 200) undoStack.removeFirst()
            redoStack.clear(); pendingUndo = null
        }
        project.sortNotes()
        dirty = true; version++
        audio = audio // keep last audio for playback until new render arrives
        notifyProject()
        if (replan) schedulePlan()
    }

    /** Discards an edit started with [beginEdit] without changes. */
    fun cancelEdit() { pendingUndo = null }

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(ProjectSerializer.toJson(project))
        restore(s)
    }

    fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(ProjectSerializer.toJson(project))
        restore(s)
    }

    private fun restore(json: String) {
        val p = ProjectSerializer.fromJson(json)
        project = p
        selection.retainAll(p.notes.map { it.id }.toSet())
        dirty = true; version++
        notifyProject(); notifySelection(); schedulePlan()
    }

    fun selectedNotes(): List<Note> = project.notes.filter { it.id in selection }

    fun select(ids: Collection<Long>, add: Boolean = false) {
        if (!add) selection.clear()
        selection.addAll(ids); notifySelection()
    }

    fun clearSelection() { if (selection.isNotEmpty()) { selection.clear(); notifySelection() } }

    fun deleteSelected() {
        if (selection.isEmpty()) return
        beginEdit()
        project.notes.removeAll { it.id in selection }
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
            project.notes.add(c); ids.add(c.id)
        }
        commit(); select(ids)
    }

    /** Assigns lyrics to the selected notes (and following ones) from a space separated list. */
    fun setLyrics(first: Note, text: String) {
        val parts = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        beginEdit()
        val ordered = project.notes.sortedBy { it.position }
        val startIdx = ordered.indexOfFirst { it.id == first.id }
        for ((k, s) in parts.withIndex()) ordered.getOrNull(startIdx + k)?.lyric = s
        commit()
    }

    fun setBpm(bpm: Double) { beginEdit(); project.bpm = bpm.coerceIn(20.0, 400.0); commit() }
    fun setMeter(beats: Int, unit: Int) { beginEdit(); project.beatPerBar = beats.coerceIn(1, 32); project.beatUnit = unit; commit(false) }
    fun rename(name: String) { project.name = name.ifBlank { project.name }; dirty = true; notifyProject() }

    // ---------------- voice ----------------
    fun setVoicebank(id: String, keepPhonemizer: Boolean = false) {
        voicebankLoading = true
        listeners.forEach { it.onVoiceChanged() }
        app.io.execute {
            val vb = try { app.loadVoicebank(id) } catch (e: Exception) { null }
            app.runOnMain {
                voicebankLoading = false
                voicebank = vb
                if (vb != null) {
                    app.lastVoicebank = id
                    if (project.voicebankId != id) { project.voicebankId = id; dirty = true }
                    if (!keepPhonemizer || project.phonemizerId == null) project.phonemizerId = PhoneticSystemDetector.analyze(vb).phonemizerId
                } else message(t("open_failed") + ": " + id)
                listeners.forEach { it.onVoiceChanged() }
                version++; schedulePlan(0)
            }
        }
    }

    fun setPhonemizer(id: String) {
        beginEdit(); project.phonemizerId = id; commit()
        listeners.forEach { it.onVoiceChanged() }
    }

    // ---------------- planning & rendering ----------------
    fun schedulePlan(delayMs: Long = 250) {
        planRunnable?.let { app.main.removeCallbacks(it) }
        val r = Runnable { runPlan() }
        planRunnable = r
        app.main.postDelayed(r, delayMs)
    }

    private fun runPlan() {
        val vb = voicebank
        val snapshot = ProjectSerializer.fromJson(ProjectSerializer.toJson(project))
        val v = version
        val auto = app.autoRender
        renderToken?.cancel()
        val token = CancellationToken()
        renderToken = token
        val endTick = snapshot.endTick + 1920
        app.renderHandler.post {
            val axis = TimeAxis(snapshot.bpm)
            val pitch = try { RenderEngine.computePitch(snapshot, axis, -480, endTick) } catch (e: Exception) { null }
            val pl = if (vb != null && snapshot.notes.isNotEmpty()) try {
                RenderPlanner.plan(snapshot, vb, PhonemizerRegistry.create(snapshot.phonemizerId))
            } catch (e: Exception) { null } else null
            app.runOnMain {
                if (v != version) return@runOnMain
                plan = pl; pitchCurve = pitch; pitchCurveStart = -480
                listeners.forEach { it.onPlanReady() }
            }
            if (pl != null && auto && !token.cancelled) doRender(pl, v, token, null)
        }
    }

    private fun doRender(pl: RenderPlan, v: Int, token: CancellationToken, then: ((RenderResult?) -> Unit)?) {
        app.runOnMain { rendering = true; renderProgress = 0f; renderError = null; notifyRender() }
        try {
            val res = app.engine.render(pl, token) { p -> app.runOnMain { renderProgress = p; notifyRender() } }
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

    /** Ensures audio for the current version is available, rendering if needed. */
    fun withAudio(then: (RenderResult?) -> Unit) {
        val a = audio
        if (a != null && audioVersion == version) { then(a); return }
        val vb = voicebank
        if (vb == null) { message(t("need_voice")); then(null); return }
        if (project.notes.isEmpty()) { message(t("nothing_to_render")); then(null); return }
        val snapshot = ProjectSerializer.fromJson(ProjectSerializer.toJson(project))
        val v = version
        renderToken?.cancel()
        val token = CancellationToken(); renderToken = token
        app.renderHandler.post {
            val pl = try { RenderPlanner.plan(snapshot, vb, PhonemizerRegistry.create(snapshot.phonemizerId)) } catch (e: Exception) { null }
            if (pl == null) { app.runOnMain { then(null) }; return@post }
            doRender(pl, v, token, then)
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

    /** Renders and plays only the given notes (note preview / play selection). */
    fun previewNotes(ids: Set<Long>) {
        val vb = voicebank ?: run { message(t("need_voice")); return }
        val snapshot = ProjectSerializer.fromJson(ProjectSerializer.toJson(project))
        app.renderHandler.post {
            try {
                val pl = RenderPlanner.plan(snapshot, vb, PhonemizerRegistry.create(snapshot.phonemizerId))
                val res = app.engine.render(pl, null, ids)
                if (res.samples.isNotEmpty()) app.runOnMain { player.play(res.samples, res.startMs, res.startMs); notifyRender() }
            } catch (e: Exception) { }
        }
    }
}
