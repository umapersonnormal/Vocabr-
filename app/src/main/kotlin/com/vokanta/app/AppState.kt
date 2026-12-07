package com.vokanta.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import com.vokanta.core.audio.SampleBank
import com.vokanta.core.project.Project
import com.vokanta.core.project.ProjectSerializer
import com.vokanta.core.render.RenderEngine
import com.vokanta.core.render.Wavtool
import com.vokanta.core.voicebank.Voicebank
import com.vokanta.core.voicebank.VoicebankLoader
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Application-wide services: settings, voicebank library, render engine, background threads, project storage. */
class AppState private constructor(val context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("vokanta", Context.MODE_PRIVATE)
    val main = Handler(Looper.getMainLooper())
    /** Single worker for planning/rendering (keeps the engine single-threaded). */
    private val renderThread = HandlerThread("vokanta-render", android.os.Process.THREAD_PRIORITY_AUDIO).apply { start() }
    val renderHandler = Handler(renderThread.looper)
    /** Pool for IO (imports, loading). */
    val io = Executors.newFixedThreadPool(2)

    /** Caches scale with the heap the phone gives the app (see RenderEngine.heapShare). */
    val sampleBank = SampleBank(RenderEngine.heapShare(6, 96), File(context.cacheDir, "analysis"))
    val engine = RenderEngine(sampleBank)
    private val voicebanks = ConcurrentHashMap<String, Voicebank>()

    init {
        I18n.setLanguage(prefs.getString("lang", "system"))
        engine.wavtool = Wavtool(prefs.getBoolean("phaseComp", true))
    }

    // ---------- settings ----------
    var autoRender: Boolean
        get() = prefs.getBoolean("autoRender", true)
        set(v) { prefs.edit().putBoolean("autoRender", v).apply() }
    var notePreview: Boolean
        get() = prefs.getBoolean("notePreview", true)
        set(v) { prefs.edit().putBoolean("notePreview", v).apply() }
    var exportSampleRate: Int
        get() = prefs.getInt("exportRate", 44100)
        set(v) { prefs.edit().putInt("exportRate", v).apply() }
    var exportBits: Int
        get() = prefs.getInt("exportBits", 16)
        set(v) { prefs.edit().putInt("exportBits", v).apply() }
    var defaultLyric: String
        get() = prefs.getString("defaultLyric", "ら") ?: "ら"
        set(v) { prefs.edit().putString("defaultLyric", v).apply() }
    var lastVoicebank: String?
        get() = prefs.getString("lastVoicebank", null)
        set(v) { prefs.edit().putString("lastVoicebank", v).apply() }

    fun setPhaseComp(v: Boolean) { prefs.edit().putBoolean("phaseComp", v).apply(); engine.wavtool = Wavtool(v); engine.clearCaches() }

    // ---------- storage ----------
    /** Candidate roots for the voicebank library (internal + app-specific external volumes). */
    fun storageOptions(): List<Pair<String, File>> {
        val list = ArrayList<Pair<String, File>>()
        list.add(t("storage_internal") to File(context.filesDir, "voicebanks"))
        val ext = context.getExternalFilesDirs(null)
        ext.forEachIndexed { i, f -> if (f != null) list.add((if (i == 0) t("storage_external") else t("storage_sd") + " ${i}") to File(f, "voicebanks")) }
        return list
    }

    val libraryDir: File
        get() {
            val p = prefs.getString("libraryDir", null)
            val f = if (p != null) File(p) else (storageOptions().getOrNull(1)?.second ?: File(context.filesDir, "voicebanks"))
            f.mkdirs()
            return f
        }

    fun setLibraryDir(f: File) { prefs.edit().putString("libraryDir", f.path).apply() }

    val projectsDir: File get() = File(context.filesDir, "projects").apply { mkdirs() }
    val autosaveFile: File get() = File(context.filesDir, "autosave.vokanta")
    val sessionLock: File get() = File(context.filesDir, "session.lock")

    // ---------- voicebanks ----------
    fun libraryEntries(): List<File> = (libraryDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: emptyList())
        .flatMap { VoicebankLoader.findVoicebankRoots(it).ifEmpty { emptyList() } }
        .sortedBy { it.name.lowercase() }

    /** Loads (or returns cached) voicebank. Call off the UI thread. */
    fun loadVoicebank(id: String): Voicebank? {
        voicebanks[id]?.let { return it }
        val dir = File(libraryDir, id)
        if (!dir.isDirectory) return null
        val vb = VoicebankLoader.load(dir, id)
        voicebanks[id] = vb
        return vb
    }

    fun idOf(dir: File): String = dir.relativeTo(libraryDir).path

    fun cachedVoicebank(id: String?): Voicebank? = id?.let { voicebanks[it] }

    fun forgetVoicebank(id: String) { voicebanks.remove(id); sampleBank.clear(); engine.clearCaches() }

    // ---------- projects ----------
    fun saveProject(p: Project, file: File) = ProjectSerializer.save(p, file)
    fun listProjects(): List<File> = projectsDir.listFiles { f -> ProjectSerializer.EXTENSIONS.any { e -> f.name.endsWith(e) } }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun runOnMain(r: () -> Unit) { main.post(r) }

    companion object {
        @Volatile private var inst: AppState? = null
        fun get(c: Context): AppState = inst ?: synchronized(this) { inst ?: AppState(c.applicationContext).also { inst = it } }
    }
}
