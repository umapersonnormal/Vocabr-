package com.vokanta.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.vokanta.app.ui.Theme
import com.vokanta.app.ui.Ui
import com.vokanta.core.audio.Resample
import com.vokanta.core.audio.WavIO
import com.vokanta.core.project.MidiImporter
import com.vokanta.core.project.Project
import com.vokanta.core.project.ProjectSerializer
import com.vokanta.core.project.UstImporter
import com.vokanta.core.project.UstxImporter
import com.vokanta.core.project.VsqxImporter
import com.vokanta.core.voicebank.VoicebankInstaller
import java.io.File
import java.io.IOException

/** Single activity hosting the screens (home, editor, library, settings) and the Storage Access Framework flows. */
class MainActivity : Activity() {
    lateinit var app: AppState
    lateinit var ctl: EditorController
    private lateinit var host: FrameLayout
    var editor: EditorScreen? = null
        private set
    private var screen = "home"
    private var libraryPickMode = false
    private val autosaveTask = object : Runnable { override fun run() { ctl.autosave(); host.postDelayed(this, 20000) } }

    /** The system is short of memory: drop the audio caches (they are rebuilt on demand) instead of being killed. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::app.isInitialized && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            app.engine.clearCaches(); com.vokanta.core.render.AudioTracks.clearCache()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        app = AppState.get(this)
        ctl = editorControllerFor(app)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        host = FrameLayout(this).apply { setBackgroundColor(Theme.panel) }  // visible only behind the system bars
        setContentView(host)
        setupEdgeToEdge()
        val crashed = app.sessionLock.exists() && app.autosaveFile.exists()
        app.sessionLock.writeText(System.currentTimeMillis().toString())
        showHome()
        if (crashed) offerRecovery()
        host.postDelayed(autosaveTask, 20000)
        handleViewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleViewIntent(intent) }

    private fun handleViewIntent(i: Intent?) {
        val uri = i?.data ?: return
        if (i.action == Intent.ACTION_VIEW) importProjectUri(uri)
    }

    override fun onPause() { super.onPause(); ctl.autosave(); ctl.player.stop() }

    // The session lock marks "app in use": recovery is offered after a crash or a kill only when there were unsaved edits.
    override fun onStart() { super.onStart(); try { app.sessionLock.writeText(System.currentTimeMillis().toString()) } catch (e: Exception) {} }
    override fun onStop() { super.onStop(); if (!ctl.dirty) app.sessionLock.delete() }

    /**
     * Edge-to-edge (mandatory when targeting API 35+): the app draws behind the status/navigation bars and pads its
     * content by the system bar, display cutout and keyboard insets; the bars show the panel colour behind them.
     * Older versions keep the classic coloured bars.
     */
    private fun setupEdgeToEdge() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            @Suppress("DEPRECATION") run { window.statusBarColor = android.graphics.Color.TRANSPARENT; window.navigationBarColor = android.graphics.Color.TRANSPARENT }
            if (android.os.Build.VERSION.SDK_INT >= 29) { window.isStatusBarContrastEnforced = false; window.isNavigationBarContrastEnforced = false }
            window.decorView.setBackgroundColor(Theme.panel)
            host.setOnApplyWindowInsetsListener { v, insets ->
                val t = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime()
                val i = insets.getInsets(t)
                v.setPadding(i.left, i.top, i.right, i.bottom)
                android.view.WindowInsets.CONSUMED
            }
            host.requestApplyInsets()
        } else {
            @Suppress("DEPRECATION") run { window.statusBarColor = Theme.panel; window.navigationBarColor = Theme.panel }
        }
    }

    /**
     * Back navigation. From API 33 (and always when targeting API 36, where onBackPressed is no longer called) back
     * goes through OnBackInvokedCallback; the callback is registered only away from the home screen, so on the home
     * screen the system performs (and animates) "back to home" itself.
     */
    private var backCallback: Any? = null
    /** For tests: the registered back callback (API 33+), null on the home screen. */
    internal val backCallbackForTest: android.window.OnBackInvokedCallback? get() = backCallback as android.window.OnBackInvokedCallback?
    val currentScreen: String get() = screen

    private fun updateBackCallback() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val d = onBackInvokedDispatcher
        if (screen != "home" && backCallback == null) {
            val cb = android.window.OnBackInvokedCallback { handleBack() }
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        } else if (screen == "home" && backCallback != null) {
            d.unregisterOnBackInvokedCallback(backCallback as android.window.OnBackInvokedCallback)
            backCallback = null
        }
    }

    /** Back inside the app; returns false when there is nothing to go back to (home screen). */
    fun handleBack(): Boolean {
        when (screen) {
            "editor" -> if (editor?.onBack() != true) leaveEditor()
            "licenses" -> openSettings()
            "library", "settings" -> if (editor != null && (screen == "settings" || libraryPickMode)) showEditor() else showHome()
            else -> return false
        }
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        host.removeCallbacks(autosaveTask)
        if (isFinishing) { if (!ctl.dirty) app.sessionLock.delete() }
    }

    /** Android 12 and older (and API 33+ devices if the callback is not registered): classic back key. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBack()) { if (ctl.dirty) ctl.autosave(); @Suppress("DEPRECATION") super.onBackPressed() }
    }

    // ---------------- navigation ----------------
    private fun setScreen(v: View, name: String) {
        host.removeAllViews(); host.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); screen = name
        updateBackCallback()
    }

    fun showHome() {
        editor?.dispose(); editor = null
        setScreen(HomeScreen(this).root, "home")
    }

    fun showEditor() {
        if (editor == null) editor = EditorScreen(this, ctl)
        setScreen(editor!!.root, "editor")
    }

    fun leaveEditor() { confirmUnsaved { ctl.player.stop(); showHome() } }

    fun openLibrary(pick: Boolean) {
        libraryPickMode = pick
        if (!pick) { editor?.dispose(); editor = null }
        setScreen(LibraryScreen(this, pick).root, "library")
    }

    fun openSettings() { setScreen(SettingsScreen(this).root, "settings") }

    fun openLicenses() { setScreen(LicensesScreen(this).root, "licenses") }

    fun newProject() { ctl.newProject(); showEditor() }

    fun openProjectFile(f: File) {
        try { ctl.load(ProjectSerializer.load(f), f); showEditor() } catch (e: Exception) { Ui.toast(this, t("open_failed") + ": " + e.message) }
    }

    fun showOpenProject() {
        val files = app.listProjects()
        val items = files.map { it.name.removeSuffix(".vokanta").removeSuffix(".vocab") } + ("📂 " + t("open_file"))
        Ui.choose(this, t("open_project"), items) { i -> if (i < files.size) openProjectFile(files[i]) else pickImportFile() }
    }

    fun confirmUnsaved(then: () -> Unit) {
        if (!ctl.dirty || ctl.project.tracks.all { it.notes.isEmpty() }) { then(); return }
        Ui.dialog(this).setTitle(ctl.project.name).setMessage(t("unsaved_changes"))
            .setPositiveButton(t("save")) { _, _ -> try { ctl.save() } catch (e: Exception) {}; then() }
            .setNeutralButton(t("dont_save")) { _, _ -> app.autosaveFile.delete(); then() }
            .setNegativeButton(t("cancel"), null).show()
    }

    private fun offerRecovery() {
        Ui.dialog(this).setTitle(t("recover_title")).setMessage(t("recover_msg"))
            .setPositiveButton(t("recover")) { _, _ ->
                try {
                    val p = ProjectSerializer.load(app.autosaveFile)
                    val meta = File(app.autosaveFile.path + ".meta").takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
                    ctl.load(p, meta?.let { File(it) })
                    ctl.beginEdit(); ctl.commit(false)
                    showEditor()
                } catch (e: Exception) { Ui.toast(this, t("open_failed")) }
            }
            .setNegativeButton(t("discard")) { _, _ -> app.autosaveFile.delete() }.show()
    }

    // ---------------- SAF ----------------
    fun pickVoicebankZip() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "application/x-zip"))
    }, REQ_ZIP)

    fun pickVoicebankFolder() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)

    fun pickImportFile() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, REQ_IMPORT)

    fun exportWav() {
        if (ctl.project.tracks.all { it.notes.isEmpty() }) { Ui.toast(this, t("nothing_to_render")); return }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "audio/wav"; putExtra(Intent.EXTRA_TITLE, ctl.project.name + ".wav")
        }, REQ_EXPORT_WAV)
    }

    fun exportProjectFile() = startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, ctl.project.name + ".vokanta")
    }, REQ_EXPORT_PROJECT)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_ZIP -> importZip(uri)
            REQ_FOLDER -> importFolder(uri)
            REQ_IMPORT -> importProjectUri(uri)
            REQ_EXPORT_WAV -> doExportWav(uri)
            REQ_EXPORT_PROJECT -> try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(ProjectSerializer.toJson(ctl.project).toByteArray()) }
                Ui.toast(this, t("saved"))
            } catch (e: Exception) { Ui.toast(this, t("export_failed") + ": " + e.message) }
        }
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: "arquivo"
            }
        } catch (e: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo"
    }

    private fun importZip(uri: Uri) {
        val token = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = Ui.ProgressDialog(this, t("importing"), true) { token.set(true) }
        dlg.show()
        val name = displayName(uri)
        app.io.execute {
            val tmp = File(cacheDir, "import-" + System.nanoTime() + ".zip")
            try {
                val total = try { contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (e: Exception) { -1L }
                contentResolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().buffered(1 shl 16).use { out ->
                        val buf = ByteArray(1 shl 16); var done = 0L; var n: Int
                        while (input.read(buf).also { n = it } >= 0) {
                            if (token.get()) throw VoicebankInstaller.CancelledException()
                            out.write(buf, 0, n); done += n
                            if (total > 0) { val f = done.toFloat() / total * 0.3f; app.runOnMain { dlg.update(f, name) } }
                        }
                    }
                }
                val res = VoicebankInstaller(app.libraryDir).installZip(tmp, object : VoicebankInstaller.Progress {
                    override fun onProgress(done: Long, total: Long, current: String) {
                        app.runOnMain { dlg.update(0.3f + 0.7f * (if (total > 0) done.toFloat() / total else 0f), current) }
                    }
                    override fun isCancelled() = token.get()
                })
                app.runOnMain { dlg.dismiss(); afterImport(res.installedDirs.firstOrNull(), res.warnings) }
            } catch (e: Throwable) {
                app.runOnMain { dlg.dismiss(); if (e !is VoicebankInstaller.CancelledException) Ui.dialog(this).setTitle(t("import_failed")).setMessage(e.message ?: e.toString()).setPositiveButton(t("ok"), null).show() }
            } finally { tmp.delete() }
        }
    }

    private fun importFolder(tree: Uri) {
        val token = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = Ui.ProgressDialog(this, t("importing"), true) { token.set(true) }
        dlg.show()
        app.io.execute {
            val staging = File(cacheDir, "folder-" + System.nanoTime())
            try {
                val rootId = DocumentsContract.getTreeDocumentId(tree)
                val rootName = rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "voicebank" }
                val dest = File(staging, rootName)
                var count = 0
                fun copy(docId: String, dir: File) {
                    dir.mkdirs()
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
                    contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            if (token.get()) throw VoicebankInstaller.CancelledException()
                            val id = c.getString(0); val nm = c.getString(1); val mime = c.getString(2)
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) copy(id, File(dir, nm))
                            else {
                                val u = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                                contentResolver.openInputStream(u)!!.use { inp -> File(dir, nm).outputStream().use { inp.copyTo(it) } }
                                count++
                                if (count % 10 == 0) app.runOnMain { dlg.update(0.5f, "$count · $nm") }
                            }
                        }
                    }
                }
                copy(rootId, dest)
                val res = VoicebankInstaller(app.libraryDir).installFolder(dest)
                app.runOnMain { dlg.dismiss(); afterImport(res.installedDirs.firstOrNull(), res.warnings) }
            } catch (e: Throwable) {
                app.runOnMain { dlg.dismiss(); if (e !is VoicebankInstaller.CancelledException) Ui.dialog(this).setTitle(t("import_failed")).setMessage(e.message ?: e.toString()).setPositiveButton(t("ok"), null).show() }
            } finally { staging.deleteRecursively() }
        }
    }

    private fun afterImport(dir: File?, warnings: List<String>) {
        Ui.toast(this, t("import_done"))
        if (warnings.isNotEmpty()) Ui.dialog(this).setTitle(t("warnings")).setMessage(warnings.take(20).joinToString("\n")).setPositiveButton(t("ok"), null).show()
        if (dir != null) {
            val id = app.idOf(dir)
            app.forgetVoicebank(id)
            if (screen == "library" || screen == "home") openLibrary(libraryPickMode)
            if (ctl.voicebank == null) { ctl.setVoicebank(id); app.lastVoicebank = id }
        }
    }

    private fun importProjectUri(uri: Uri) {
        val name = displayName(uri).lowercase()
        app.io.execute {
            try {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                if (name.endsWith(".wav") || (bytes.size > 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WAVE")) {
                    WavIO.read(bytes, name) // validates the file
                    val dir = File(filesDir, "audio").apply { mkdirs() }
                    val f = File(dir, System.currentTimeMillis().toString() + ".wav")
                    f.writeBytes(bytes)
                    app.runOnMain {
                        if (editor == null) { ctl.newProject() }
                        ctl.addAudioTrack(f, displayName(uri).substringBeforeLast('.'))
                        showEditor()
                    }
                    return@execute
                }
                val p: Project = when {
                    name.endsWith(".vsqx") || (bytes.size > 5 && String(bytes, 0, minOf(bytes.size, 400), Charsets.UTF_8).contains("<vsq")) -> VsqxImporter.import(bytes)
                    name.endsWith(".ustx") -> UstxImporter.import(String(bytes, Charsets.UTF_8))
                    name.endsWith(".ust") -> UstImporter.import(bytes)
                    name.endsWith(".mid") || name.endsWith(".midi") || (bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "MThd") -> MidiImporter.import(bytes, app.defaultLyric)
                    else -> {
                        val text = String(bytes, Charsets.UTF_8)
                        when {
                            text.trimStart().startsWith("{") -> ProjectSerializer.fromJson(text)
                            text.contains("[#SETTING]") || text.contains("[#0000]") -> UstImporter.import(bytes)
                            text.contains("voice_parts") -> UstxImporter.import(text)
                            else -> throw IOException("formato não reconhecido")
                        }
                    }
                }
                if (p.name == "Novo projeto") p.name = displayName(uri).substringBeforeLast('.')
                for (t in p.tracks) {
                    t.voicebankId = t.voicebankId?.takeIf { File(app.libraryDir, it).isDirectory } ?: ctl.voicebank?.id ?: app.lastVoicebank
                    if (t.phonemizerId == null && t.voicebankId == ctl.voicebank?.id) t.phonemizerId = ctl.track.phonemizerId
                }
                app.runOnMain { ctl.load(p, null); ctl.beginEdit(); ctl.commit(false); showEditor() }
            } catch (e: Throwable) {
                app.runOnMain { Ui.toast(this, t("open_failed") + ": " + (e.message ?: "")) }
            }
        }
    }

    private fun doExportWav(uri: Uri) {
        val token = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = Ui.ProgressDialog(this, t("export_wav"), true) { token.set(true); ctl.cancelRender() }
        dlg.show(); dlg.update(0.1f, t("rendering"))
        ctl.withAudio { res ->
            if (res == null || token.get()) { dlg.dismiss(); return@withAudio }
            val rate = app.exportSampleRate; val bits = app.exportBits
            app.io.execute {
                try {
                    // the file starts at the beginning of the timeline (0 ms); streamed, no copy of the whole song
                    contentResolver.openOutputStream(uri, "wt")!!.buffered(1 shl 16).use { out -> WavIO.writeTimeline(out, res.samples, res.startMs, rate, bits) }
                    app.runOnMain { dlg.dismiss(); Ui.toast(this, t("exported") + " (${rate} Hz, $bits bit)") }
                } catch (e: Throwable) {
                    app.runOnMain { dlg.dismiss(); Ui.toast(this, t("export_failed") + ": " + (e.message ?: e.javaClass.simpleName)) }
                }
            }
        }
    }

    companion object {
        const val REQ_ZIP = 11; const val REQ_FOLDER = 12; const val REQ_IMPORT = 13; const val REQ_EXPORT_WAV = 14; const val REQ_EXPORT_PROJECT = 15
        @Volatile private var controller: EditorController? = null
        fun editorControllerFor(app: AppState): EditorController = controller ?: EditorController(app).also { controller = it }
    }
}
