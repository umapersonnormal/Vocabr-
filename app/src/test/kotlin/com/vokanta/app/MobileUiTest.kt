package com.vokanta.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.vokanta.app.ui.PianoRollView
import com.vokanta.core.testutil.SyntheticVoicebank
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Runs the real Android framework (Robolectric) against the app: first-run screen, voicebank library,
 * editor, touch editing in the piano roll, phonemization and background rendering, and screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MobileUiTest {
    private fun idleUntil(timeoutMs: Long = 20000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        }
        fail("timeout waiting for condition")
    }

    private fun texts(v: View, out: MutableList<String> = ArrayList()): List<String> {
        if (v is TextView) out.add(v.text.toString())
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun shot(v: View, name: String) {
        val dir = File(System.getProperty("vokanta.screenshots") ?: "build/screenshots"); dir.mkdirs()
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun layout(act: MainActivity) {
        val root = act.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1233, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1233, 2600)
    }

    private fun touch(v: View, action: Int, x: Float, y: Float, down: Long) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        v.dispatchTouchEvent(e); e.recycle()
    }

    @Test fun firstRunEditorAndSynthesis() {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("vokanta", 0).edit().putString("lang", "pt-BR").commit(); I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        layout(act)
        val home = texts(act.window.decorView)
        assertTrue(home.contains("Novo projeto")); assertTrue(home.contains("Importar voicebank"))
        assertTrue(home.contains("Biblioteca de vozes")); assertTrue(home.contains("Abrir projeto"))
        shot(act.window.decorView, "01-home")

        // install a synthetic (legally redistributable) voicebank into the library, as the import would
        val app = act.app
        SyntheticVoicebank.create(File(app.libraryDir, "synthetic-cv"), "cv", 220.0, "Voz de Teste")
        act.openLibrary(pick = false); layout(act)
        idleUntil { texts(act.window.decorView).any { it.contains("JA CV") } }
        shot(act.window.decorView, "02-library")

        act.newProject()
        act.ctl.setVoicebank("synthetic-cv")
        idleUntil { act.ctl.voicebank != null }
        layout(act)
        assertEquals("ja-cv", act.ctl.track.phonemizerId)
        val roll = find(act.window.decorView) { it is PianoRollView } as PianoRollView
        assertTrue(roll.width > 0 && roll.height > 0)
        roll.vp.scrollY = (com.vokanta.app.ui.Viewport.MAX_TONE - 70) * roll.vp.keyH

        // tap to create three notes, drag the last one up one semitone
        val y = roll.yOf(67) + 5
        var t0 = SystemClock.uptimeMillis()
        for ((i, x) in listOf(0, 480, 960).withIndex()) {
            val px = roll.xOf(x.toFloat() + 20)
            touch(roll, MotionEvent.ACTION_DOWN, px, roll.yOf(64 + i) + 5, t0)
            touch(roll, MotionEvent.ACTION_UP, px, roll.yOf(64 + i) + 5, t0)
            t0 += 1000
            SystemClock.sleep(400)
        }
        assertEquals(3, act.ctl.notes.size)
        act.ctl.setLyrics(act.ctl.notes.first(), "か な ら")
        assertEquals(listOf("か", "な", "ら"), act.ctl.notes.map { it.lyric })
        // move
        val n2 = act.ctl.notes[2]
        val x2 = roll.xOf(n2.position + 60f); val y2 = roll.yOf(n2.tone) + 5
        val td = SystemClock.uptimeMillis()
        touch(roll, MotionEvent.ACTION_DOWN, x2, y2, td)
        touch(roll, MotionEvent.ACTION_MOVE, x2, y2 - roll.vp.keyH, td)
        touch(roll, MotionEvent.ACTION_UP, x2, y2 - roll.vp.keyH, td)
        assertEquals(67, act.ctl.notes[2].tone)
        // undo / redo
        act.ctl.undo(); assertEquals(66, act.ctl.notes[2].tone)
        act.ctl.redo(); assertEquals(67, act.ctl.notes[2].tone)

        // phonemes and background render
        idleUntil { act.ctl.plan?.phonemes?.size == 3 && !act.ctl.rendering && act.ctl.audio != null }
        assertEquals(listOf("- か", "な", "ら"), act.ctl.plan!!.phonemes.map { it.phoneme })
        val audio = act.ctl.audio!!
        assertTrue(audio.samples.size > 44100)
        assertTrue(audio.samples.any { Math.abs(it) > 0.05f })
        act.ctl.select(listOf(act.ctl.notes[1].id))
        layout(act)
        shot(act.window.decorView, "03-editor")

        // save + reopen
        val f = act.ctl.save()
        assertTrue(f.isFile)
        act.openProjectFile(f)
        assertEquals(3, act.ctl.notes.size)
        assertEquals("ら", act.ctl.notes[2].lyric)
    }

    /** Real voicebank supplied by the user (not in the repository): import, phonemize, render, properties panel. */
    @Test fun realVoicebankInApp() {
        val zip = System.getenv("VOKANTA_REAL_VOICEBANK_ZIP")
        org.junit.Assume.assumeTrue(zip != null && File(zip).isFile)
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("vokanta", 0).edit().putString("lang", "pt-BR").commit(); I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val res = com.vokanta.core.voicebank.VoicebankInstaller(act.app.libraryDir).installZip(File(zip!!))
        val id = act.app.idOf(res.installedDirs[0])
        act.newProject()
        act.ctl.setVoicebank(id)
        idleUntil { act.ctl.voicebank != null }
        assertEquals("ja-cv", act.ctl.track.phonemizerId)
        val p = act.ctl.project
        act.ctl.beginEdit()
        var pos = 0
        for ((tone, l) in listOf(67 to "ka", 69 to "sa", 71 to "ne", 72 to "te", 74 to "to", 72 to "a")) { act.ctl.addNote(pos, 480, tone, l); pos += 480 }
        act.ctl.notes.last().duration = 960; act.ctl.notes.last().vibrato.length = 70.0
        act.ctl.commit()
        idleUntil(60000) { act.ctl.plan?.phonemes?.size == 6 && !act.ctl.rendering && act.ctl.audio != null }
        assertEquals(listOf("- か", "さ", "ね", "て", "と", "* あ"), act.ctl.plan!!.phonemes.map { it.phoneme })
        assertTrue(act.ctl.plan!!.missing.isEmpty())
        assertTrue(act.ctl.audio!!.samples.any { Math.abs(it) > 0.1f })
        act.ctl.select(listOf(act.ctl.notes[1].id))
        val toggle = find(act.window.decorView) { it.contentDescription == "Propriedades" }!!
        toggle.performClick()
        layout(act)
        (find(act.window.decorView) { it is PianoRollView } as PianoRollView).zoomToFit()
        layout(act)
        shot(act.window.decorView, "04-real-voicebank-properties")
        // phoneme editor with a bank containing two-kana aliases (きゃ...) used to crash on suggestions
        act.editor!!.showPhonemeDialog(act.ctl.plan!!.phonemes[1])
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(texts(act.window.decorView).any { it == "さ" })
    }

    @Test fun multipleTracks() {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("vokanta", 0).edit().putString("lang", "pt-BR").commit(); I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        SyntheticVoicebank.create(File(act.app.libraryDir, "synthetic-a"), "cv", 220.0, "Voz A")
        SyntheticVoicebank.create(File(act.app.libraryDir, "synthetic-b"), "cv", 300.0, "Voz B")
        act.newProject()
        act.ctl.setVoicebank("synthetic-a")
        idleUntil { act.ctl.voicebank?.name == "Voz A" }
        layout(act)
        val first = act.ctl.track
        act.ctl.beginEdit(); for (i in 0 until 4) act.ctl.addNote(i * 480, 480, 60 + i * 2, "ら"); act.ctl.commit()
        // "+ Adicionar faixa"
        val add = find(act.window.decorView) { it.contentDescription == "Adicionar faixa" }!!
        add.performClick()
        assertEquals(2, act.ctl.project.tracks.size)
        val second = act.ctl.track
        assertNotSame(first, second)
        assertEquals("synthetic-a", second.voicebankId)
        act.ctl.setVoicebank("synthetic-b")
        idleUntil { act.ctl.voicebank?.name == "Voz B" }
        assertEquals(0, act.ctl.notes.size)
        act.ctl.beginEdit(); for (i in 0 until 4) act.ctl.addNote(i * 480, 480, 67 + i, "あ"); act.ctl.commit()
        assertEquals(4, first.notes.size); assertEquals(4, second.notes.size)
        idleUntil(30000) { act.ctl.planOf(first) != null && act.ctl.planOf(second) != null && !act.ctl.rendering && act.ctl.audio != null }
        val mix = act.ctl.audio!!
        assertTrue(mix.samples.any { Math.abs(it) > 0.05f })
        // mute / solo / rename / move / undo
        act.ctl.setTrackMute(second, true); assertTrue(second.mute)
        act.ctl.setTrackSolo(second, true); assertTrue(second.solo); assertFalse(second.mute)
        act.ctl.renameTrack(second, "Harmonia")
        act.ctl.moveTrack(second, -1)
        assertEquals("Harmonia", act.ctl.project.tracks[0].name)
        act.ctl.undo(); assertEquals("Faixa 1", act.ctl.project.tracks[0].name)
        act.ctl.redo()
        act.ctl.setTrackSolo(act.ctl.project.tracks[0], false)
        act.ctl.selectTrack(act.ctl.project.tracks[1])
        assertEquals(4, act.ctl.notes.size)
        idleUntil(30000) { !act.ctl.rendering && act.ctl.audio != null }
        layout(act)
        shot(act.window.decorView, "05-tracks")
        val f = act.ctl.save()
        act.openProjectFile(f)
        assertEquals(listOf("Harmonia", "Faixa 1"), act.ctl.project.tracks.map { it.name })
        idleUntil { act.ctl.voicebankOf(act.ctl.project.tracks[0])?.name == "Voz B" && act.ctl.voicebankOf(act.ctl.project.tracks[1])?.name == "Voz A" }
        act.ctl.deleteTrack(act.ctl.project.tracks[0])
        assertEquals(1, act.ctl.project.tracks.size)
    }

    @Test fun pitchPointsAndPitchDrawing() {
        I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        act.newProject(); layout(act)
        val roll = find(act.window.decorView) { it is PianoRollView } as PianoRollView
        roll.vp.scrollY = (com.vokanta.app.ui.Viewport.MAX_TONE - 70) * roll.vp.keyH
        act.ctl.beginEdit(); val n = act.ctl.addNote(0, 960, 64, "a"); act.ctl.commit()
        roll.tool = PianoRollView.Tool.PITCH_POINTS
        val x = roll.xOf(480f); val y = roll.yOf(65) + 5
        var t0 = SystemClock.uptimeMillis()
        touch(roll, MotionEvent.ACTION_DOWN, x, y, t0); touch(roll, MotionEvent.ACTION_UP, x, y, t0)
        touch(roll, MotionEvent.ACTION_DOWN, x, y, t0); touch(roll, MotionEvent.ACTION_UP, x, y, t0)
        assertFalse(n.pitchAuto)
        assertEquals(3, n.pitchPoints.size)
        assertTrue(n.pitchPoints[1].y > 5.0) // ~ +1 semitone (tenths)
        // drag the new point down two semitones
        val py = roll.yOfToneF(64 + (n.pitchPoints[1].y / 10).toFloat())
        t0 = SystemClock.uptimeMillis() + 1000
        touch(roll, MotionEvent.ACTION_DOWN, x, py, t0)
        touch(roll, MotionEvent.ACTION_MOVE, x, py + roll.vp.keyH * 2, t0)
        touch(roll, MotionEvent.ACTION_UP, x, py + roll.vp.keyH * 2, t0)
        assertTrue(n.pitchPoints[1].y < -5.0)
        act.ctl.undo(); assertTrue(act.ctl.notes[0].pitchPoints[1].y > 5.0)
        // freehand pitch drawing writes the pitch deviation curve
        roll.tool = PianoRollView.Tool.PITCH_DRAW
        t0 = SystemClock.uptimeMillis() + 5000
        touch(roll, MotionEvent.ACTION_DOWN, roll.xOf(100f), roll.yOf(64), t0)
        touch(roll, MotionEvent.ACTION_MOVE, roll.xOf(500f), roll.yOf(66), t0)
        touch(roll, MotionEvent.ACTION_UP, roll.xOf(800f), roll.yOf(66), t0)
        assertFalse(act.ctl.track.pitd.isEmpty)
        // finger at E4 row centre over an E4 note (+1 semitone point at 480) -> deviation stays within a few semitones
        assertTrue(Math.abs(act.ctl.track.pitd.sample(100.0)) < 150)
        idleUntil { act.ctl.pitchCurve != null }
        layout(act); shot(act.window.decorView, "06-pitch")
    }

    @Test fun phonemeEditorDoesNotCrash() {
        I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        SyntheticVoicebank.create(File(act.app.libraryDir, "synthetic-ph"), "cv", 220.0, "Voz F")
        act.newProject()
        act.ctl.setVoicebank("synthetic-ph")
        idleUntil { act.ctl.voicebank?.name == "Voz F" }
        act.ctl.beginEdit(); act.ctl.addNote(0, 480, 60, "か"); act.ctl.addNote(480, 480, 62, "な"); act.ctl.commit()
        idleUntil(30000) { act.ctl.plan?.phonemes?.size == 2 }
        layout(act)
        val ph = act.ctl.plan!!.phonemes[1]
        act.editor!!.showPhonemeDialog(ph)
        shadowOf(Looper.getMainLooper()).idle()
        val dlg = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        val edits = ArrayList<android.widget.EditText>()
        fun collect(v: View) { if (v is android.widget.EditText) edits.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i)) }
        collect(dlg.window!!.decorView)
        edits[0].setText("ら"); edits[1].setText("10"); edits[2].setText("5.5"); edits[3].setText("-3")
        shadowOf(Looper.getMainLooper()).idle()
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val ov = act.ctl.notes[1].override(0)!!
        assertEquals("ら", ov.phoneme); assertEquals(10, ov.offset); assertEquals(5.5, ov.preutterDelta!!, 0.0)
        idleUntil(30000) { act.ctl.plan?.phonemes?.getOrNull(1)?.phoneme == "ら" }
        // properties panel phoneme rows
        act.ctl.select(listOf(act.ctl.notes[1].id))
        val toggle = find(act.window.decorView) { it.contentDescription == "Propriedades" || it.contentDescription == "Properties" }!!
        toggle.performClick(); layout(act)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Opens the home screen and the editor in every language and saves screenshots for visual checking. */
    @Test fun everyLanguageRenders() {
        for ((code, _) in I18n.LANGS) {
            org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("vokanta", 0).edit().putString("lang", code).commit()
            I18n.setLanguage(code)
            val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            act.app.prefs.edit().putString("lang", code).commit(); I18n.setLanguage(code); act.showHome()
            layout(act)
            assertTrue(code, texts(act.window.decorView).contains(I18n.t("new_project")))
            shot(act.window.decorView, "lang-$code-home")
            act.newProject(); layout(act)
            assertTrue(code, texts(act.window.decorView).any { it.contains(I18n.t("add_track")) })
            assertTrue(code, texts(act.window.decorView).contains(I18n.f("track_name", 1)))
            shot(act.window.decorView, "lang-$code-editor")
            act.openSettings(); layout(act)
            assertTrue(code, texts(act.window.decorView).contains(I18n.LANGS.first { it.first == code }.second))
            shot(act.window.decorView, "lang-$code-settings")
            act.finish()
        }
        I18n.setLanguage("pt-BR")
    }

    /** A long song with many tracks and notes: open, render, edit/undo many times, draw the zoomed-out piano roll. */
    @Test fun largeProject() {
        I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        SyntheticVoicebank.create(File(act.app.libraryDir, "synthetic-big"), "cv", 220.0, "Voz G")
        val p = com.vokanta.core.project.Project()
        val lyrics = listOf("か", "さ", "た", "な", "ら", "ま", "あ", "い", "う", "え", "お")
        for (k in 0 until 8) {
            val t = if (k == 0) p.tracks[0] else p.addTrack()
            t.voicebankId = "synthetic-big"; t.phonemizerId = "ja-cv"
            var pos = 0
            for (i in 0 until 800) {
                val dur = if (i % 8 == 7) 480 else 360
                p.addNote(t, pos, dur, 55 + (i * 7 + k * 3) % 17, lyrics[(i + k) % lyrics.size])
                pos += dur + if (i % 16 == 15) 240 else 0
            }
        }
        val f = File(act.app.projectsDir, "grande.vokanta"); act.app.saveProject(p, f)
        act.openProjectFile(f)
        layout(act)
        idleUntil(300000) { act.ctl.project.tracks.all { act.ctl.planOf(it) != null } && !act.ctl.rendering && act.ctl.audio != null }
        val mix = act.ctl.audio!!
        assertTrue("song ${mix.samples.size / 44100} s", mix.samples.size > 44100 * 300)
        // many edits (each one snapshots the whole project for undo) and undo/redo
        val rt = Runtime.getRuntime()
        for (i in 0 until 60) { act.ctl.beginEdit(); act.ctl.notes[i * 10].tone += 1; act.ctl.commit() }
        for (i in 0 until 30) act.ctl.undo()
        for (i in 0 until 10) act.ctl.redo()
        assertEquals(800, act.ctl.notes.size)
        // zoomed out piano roll with the pitch curve and pitch handles
        val roll = find(act.window.decorView) { it is PianoRollView } as PianoRollView
        idleUntil(300000) { act.ctl.pitchCurve != null && act.ctl.project.tracks.all { act.ctl.planOf(it) != null } }
        roll.vp.tickPerPx = 300f; roll.showPitch = true
        roll.tool = PianoRollView.Tool.PITCH_POINTS
        val t0 = System.nanoTime()
        layout(act); shot(act.window.decorView, "07-large-project")
        println("large project: draw ${(System.nanoTime() - t0) / 1e6} ms, heap used ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB")
        idleUntil(300000) { !act.ctl.rendering }
        act.ctl.cancelRender()
    }

    /** API 36: back goes through OnBackInvokedCallback (onBackPressed is not called) and the app is laid out edge-to-edge. */
    @Test fun backNavigationAndEdgeToEdge() {
        I18n.setLanguage("pt-BR")
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals("home", act.currentScreen)
        assertNull("home: the system handles back (back to launcher)", act.backCallbackForTest)
        act.openSettings()
        assertEquals("settings", act.currentScreen)
        act.backCallbackForTest!!.onBackInvoked()
        assertEquals("home", act.currentScreen)
        assertNull(act.backCallbackForTest)
        act.newProject()
        assertEquals("editor", act.currentScreen)
        act.openSettings(); act.backCallbackForTest!!.onBackInvoked()
        assertEquals("editor", act.currentScreen)
        act.backCallbackForTest!!.onBackInvoked()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("home", act.currentScreen)
        // system bar / cutout / keyboard insets become padding of the content
        val host = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val ins = android.view.WindowInsets.Builder()
            .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 72, 0, 0))
            .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 48))
            .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 600))
            .build()
        host.dispatchApplyWindowInsets(ins)
        assertEquals(72, host.paddingTop); assertEquals(600, host.paddingBottom)
        layout(act); shot(act.window.decorView, "08-edge-to-edge")
        // Settings > Licenses and credits: full notices, back returns to settings
        act.openSettings()
        val btn = find(act.window.decorView) { it is android.widget.TextView && it.text.toString() == I18n.t("licenses_credits") }!!
        btn.performClick()
        assertEquals("licenses", act.currentScreen)
        assertTrue(texts(act.window.decorView).any { it.contains("Copyright (c) 2014 StAkira") && it.contains("Carnegie Mellon University") })
        layout(act); shot(act.window.decorView, "09-licenses")
        act.backCallbackForTest!!.onBackInvoked()
        assertEquals("settings", act.currentScreen)
    }
}
