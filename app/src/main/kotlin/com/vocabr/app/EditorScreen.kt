package com.vocabr.app

import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import com.vocabr.app.ui.ExpressionLaneView
import com.vocabr.app.ui.Icon
import com.vocabr.app.ui.IconDrawable
import com.vocabr.app.ui.PianoRollView
import com.vocabr.app.ui.PropertiesPanel
import com.vocabr.app.ui.Theme
import com.vocabr.app.ui.Ui
import com.vocabr.app.ui.Viewport
import com.vocabr.core.music.MusicMath
import com.vocabr.core.phonemizer.PhoneticSystemDetector
import com.vocabr.core.phonemizer.PhonemizerRegistry
import com.vocabr.core.project.Note
import com.vocabr.core.render.RPhoneme
import java.io.File

/** Main editor: top bar, voice panel, tools, piano roll, expression lane, properties, transport. */
class EditorScreen(val act: MainActivity, val ctl: EditorController) : EditorController.Listener {
    private val c = act
    private val app = ctl.app
    private val vp = Viewport()
    val roll = PianoRollView(c, ctl, vp)
    private val lane = ExpressionLaneView(c, ctl, vp, roll.keysW)
    private val props = PropertiesPanel(c, ctl, { roll.invalidate(); lane.invalidate() }, { showPhonemeDialog(it) })
    private val wide = c.resources.configuration.screenWidthDp >= 720
    val root = Ui.vertical(c) { setBackgroundColor(Theme.bg) }

    private lateinit var titleView: TextView
    private lateinit var undoBtn: View
    private lateinit var redoBtn: View
    private lateinit var voiceName: TextView
    private lateinit var voiceLang: TextView
    private lateinit var phonemizerChip: TextView
    private lateinit var avatar: ImageView
    private lateinit var playBtn: android.widget.ImageButton
    private lateinit var timeView: TextView
    private lateinit var bpmChip: TextView
    private lateinit var statusView: TextView
    private lateinit var statusBar: ProgressBar
    private lateinit var propsHolder: FrameLayout
    private lateinit var laneHolder: View
    private val toolButtons = HashMap<PianoRollView.Tool, View>()
    private lateinit var quantChip: TextView
    private var voicePanelBody: View? = null

    private var playWasOn = false
    private val ticker = object : Runnable {
        override fun run() {
            updateTime()
            root.postDelayed(this, if (ctl.player.playing) 50 else 400)
        }
    }

    init {
        build()
        ctl.listeners.add(this)
        roll.onEditLyric = { editLyric(it) }
        roll.onNoteMenu = { n, _, _ -> noteMenu(n) }
        roll.onPhonemeTap = { showPhonemeDialog(it) }
        roll.onPreview = { n -> if (app.notePreview && !ctl.player.playing) preview(n) }
        props.onEditLyric = { editLyric(it) }
        onVoiceChanged(); onProjectChanged(); onSelectionChanged(); onRenderState()
        root.post(ticker)
    }

    fun dispose() { ctl.listeners.remove(this); root.removeCallbacks(ticker) }

    private fun build() {
        val dp = { v: Float -> Ui.dp(c, v) }
        // ---- top bar
        root.addView(Ui.horizontal(c, dp(6f)) {
            setBackgroundColor(Theme.panel)
            addView(Ui.iconButton(c, Icon.BACK, t("close")) { act.leaveEditor() })
            titleView = Ui.text(c, "", 16f, Theme.text, true).apply {
                setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6f), 0, dp(6f), 0)
                setOnClickListener { Ui.prompt(c, t("rename"), ctl.project.name) { ctl.rename(it) } }
            }
            addView(titleView, Ui.lp(0, Ui.WRAP, 1f))
            undoBtn = Ui.iconButton(c, Icon.UNDO, t("undo")) { ctl.undo() }; addView(undoBtn)
            redoBtn = Ui.iconButton(c, Icon.REDO, t("redo")) { ctl.redo() }; addView(redoBtn)
            addView(Ui.iconButton(c, Icon.SAVE, t("save")) { saveProject() })
            addView(Ui.iconButton(c, Icon.MORE, t("settings")) { overflow(it) })
        }, Ui.lp())
        // ---- voice panel
        root.addView(Ui.horizontal(c, dp(8f)) {
            background = Theme.rounded(Theme.panel2, Theme.dp(c, 16f))
            avatar = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Theme.rounded(Theme.panel3, Theme.dp(c, 22f)); clipToOutline = true
                setOnClickListener { act.openLibrary(pick = true) }
            }
            addView(avatar, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            addView(Ui.vertical(c) {
                setPadding(dp(10f), 0, dp(6f), 0)
                voiceName = Ui.text(c, "", 15f, Theme.text, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }
                addView(voiceName)
                addView(Ui.horizontal(c) {
                    voiceLang = Ui.text(c, "", 12f, Theme.text2).apply { setPadding(0, 0, dp(8f), 0) }
                    addView(voiceLang)
                    phonemizerChip = Ui.chip(c, "") { pickPhonemizer() }
                    addView(phonemizerChip)
                }, Ui.lp().apply { topMargin = dp(4f) })
            }, Ui.lp(0, Ui.WRAP, 1f))
            addView(Ui.button(c, t("change_voice"), icon = Icon.VOICE) { act.openLibrary(pick = true) })
        }, Ui.lp().apply { setMargins(dp(8f), dp(6f), dp(8f), dp(2f)) })
        // ---- tools row
        root.addView(HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(Ui.horizontal(c, dp(4f)) {
                for ((tool, icon, key) in listOf(Triple(PianoRollView.Tool.PEN, Icon.PEN, "tool_pen"), Triple(PianoRollView.Tool.SELECT, Icon.SELECT, "tool_select"), Triple(PianoRollView.Tool.PAN, Icon.HAND, "tool_pan"))) {
                    val b = Ui.iconButton(c, icon, t(key), 42f) { roll.tool = tool; refreshTools() }
                    b.background = Theme.selectable(c, Color.TRANSPARENT, Theme.panel3, Theme.dp(c, 21f))
                    toolButtons[tool] = b; addView(b)
                }
                addView(View(c), LinearLayout.LayoutParams(dp(8f), 1))
                quantChip = Ui.chip(c, "") { pickQuantize() }; addView(quantChip)
                addView(View(c), LinearLayout.LayoutParams(dp(8f), 1))
                addView(Ui.iconButton(c, Icon.COPY, t("copy"), 42f) { ctl.copySelected(); Ui.toast(c, t("copy")) })
                addView(Ui.iconButton(c, Icon.PASTE, t("paste"), 42f) { ctl.paste(roll.snap(ctl.playheadTick.toFloat())) })
                addView(Ui.iconButton(c, Icon.TRASH, t("delete"), 42f) { ctl.deleteSelected() })
                addView(Ui.iconButton(c, Icon.FIT, t("fit"), 42f) { roll.zoomToFit() })
                addView(Ui.iconButton(c, Icon.CURVE, t("curves"), 42f) { toggleLane() })
                addView(Ui.iconButton(c, Icon.SLIDERS, t("properties"), 42f) { toggleProps() })
            })
        }, Ui.lp())
        // ---- center
        val center = FrameLayout(c)
        val rowH = Ui.horizontal(c)
        val col = Ui.vertical(c)
        col.addView(roll, Ui.lp(Ui.MATCH, 0, 1f))
        laneHolder = Ui.vertical(c) {
            addView(Ui.horizontal(c) {
                setBackgroundColor(Theme.panel)
                for (k in ExpressionLaneView.Kind.values()) addView(Ui.chip(c, t(k.key)) { lane.kind = k }.apply {
                    (layoutParams as? LinearLayout.LayoutParams)
                }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { setMargins(dp(3f), dp(3f), dp(3f), dp(3f)) })
                addView(View(c), Ui.lp(0, 1, 1f))
                addView(Ui.chip(c, "⌫") { v -> lane.eraser = !lane.eraser; (v as TextView).setTextColor(if (lane.eraser) Theme.accent else Theme.text) })
            })
            addView(lane, Ui.lp(Ui.MATCH, dp(96f)))
        }
        col.addView(laneHolder, Ui.lp())
        rowH.addView(col, Ui.lp(0, Ui.MATCH, 1f))
        propsHolder = FrameLayout(c)
        if (wide) {
            rowH.addView(propsHolder, LinearLayout.LayoutParams(dp(340f), Ui.MATCH).apply { setMargins(dp(6f), dp(6f), dp(6f), dp(6f)) })
            propsHolder.addView(props.view, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            center.addView(rowH, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        } else {
            center.addView(rowH, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            propsHolder.addView(props.view, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            center.addView(propsHolder, FrameLayout.LayoutParams(Ui.MATCH, (c.resources.displayMetrics.heightPixels * 0.5f).toInt(), Gravity.BOTTOM).apply { setMargins(dp(6f), 0, dp(6f), dp(6f)) })
            propsHolder.visibility = View.GONE
        }
        root.addView(center, Ui.lp(Ui.MATCH, 0, 1f))
        // ---- transport
        root.addView(Ui.vertical(c) {
            setBackgroundColor(Theme.panel)
            statusBar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
            }
            addView(statusBar, Ui.lp(Ui.MATCH, dp(3f)))
            addView(Ui.horizontal(c, dp(6f)) {
                playBtn = Ui.iconButton(c, Icon.PLAY, "Play", 50f, Color.parseColor("#1B1B1F"), Theme.accent) { ctl.play() }
                addView(playBtn)
                addView(Ui.iconButton(c, Icon.STOP, "Stop", 46f) { ctl.stop(); ctl.playheadTick = 0; roll.invalidate() }.apply {
                    (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(4f)
                })
                timeView = Ui.text(c, "1.1  0:00.0", 13f, Theme.text2).apply { setPadding(dp(8f), 0, dp(8f), 0); typeface = android.graphics.Typeface.MONOSPACE }
                addView(timeView)
                bpmChip = Ui.chip(c, "") { editTempo() }; addView(bpmChip)
                addView(ImageView(c).apply {
                    setImageDrawable(IconDrawable(Icon.WAVE, Theme.text2, dp(20f))); setPadding(dp(8f), dp(8f), dp(6f), dp(8f))
                    contentDescription = t("volume")
                    setOnClickListener { volumeDialog() }
                })
                addView(SeekBar(c).apply {
                    visibility = if (c.resources.configuration.screenWidthDp >= 600) View.VISIBLE else View.GONE
                    max = 100; progress = ((ctl.project.trackVolume + 24) / 30 * 100).toInt().coerceIn(0, 100)
                    progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent); thumbTintList = progressTintList
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { if (u) ctl.player.setTrackVolume(p / 100f) }
                        override fun onStartTrackingTouch(s: SeekBar) {}
                        override fun onStopTrackingTouch(s: SeekBar) {}
                    })
                    progress = (ctl.player.volume * 100).toInt()
                }, Ui.lp(0, Ui.WRAP, 1f))
                addView(View(c), Ui.lp(0, 1, if (c.resources.configuration.screenWidthDp >= 600) 0f else 1f))
                statusView = Ui.text(c, "", 12f, Theme.text2).apply {
                    setPadding(dp(10f), dp(4f), dp(10f), dp(4f)); background = Theme.rounded(Theme.panel2, Theme.dp(c, 12f))
                    setSingleLine(true); maxWidth = dp(150f); ellipsize = android.text.TextUtils.TruncateAt.END
                    setOnClickListener { if (ctl.rendering) ctl.cancelRender() else ctl.renderError?.let { Ui.toast(c, it) } }
                }
                addView(statusView)
            })
        }, Ui.lp())
        refreshTools()
    }

    private fun updateTime() {
        val ms = ctl.player.positionMs() ?: ctl.msAtTick(ctl.playheadTick)
        val tick = ctl.tickAtMs(ms)
        val bar = ctl.project.ticksPerBar
        val beat = 480 * 4 / ctl.project.beatUnit
        val s = ms / 1000.0
        timeView.text = "%d.%d  %d:%04.1f".format(tick / bar + 1, (tick % bar) / beat + 1, (s / 60).toInt(), s % 60)
        val playing = ctl.player.playing
        playBtn.setImageDrawable(IconDrawable(if (playing) Icon.PAUSE else Icon.PLAY, Color.parseColor("#1B1B1F"), Ui.dp(c, 22f)))
        if (!playing && playWasOn) { val pos = ctl.player.positionMs(); if (pos != null) ctl.playheadTick = ctl.tickAtMs(pos) }
        playWasOn = playing
        if (playing) roll.invalidate()
    }

    private fun refreshTools() {
        toolButtons.forEach { (t, v) -> v.isSelected = t == roll.tool }
        val q = roll.quantize
        quantChip.text = "${t("quantize")}: " + (QUANTS.firstOrNull { it.second == q }?.first ?: "1/$q")
    }

    private fun toggleLane() { laneHolder.visibility = if (laneHolder.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
    private fun toggleProps() {
        if (wide) { propsHolder.visibility = if (propsHolder.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        else propsHolder.visibility = if (propsHolder.visibility == View.VISIBLE) View.GONE else View.VISIBLE.also { props.rebuild() }
    }

    fun onBack(): Boolean {
        if (!wide && propsHolder.visibility == View.VISIBLE) { propsHolder.visibility = View.GONE; return true }
        return false
    }

    // ---------------- listener ----------------
    override fun onProjectChanged() {
        titleView.text = (if (ctl.dirty) "● " else "") + ctl.project.name
        undoBtn.alpha = if (ctl.canUndo) 1f else 0.35f
        redoBtn.alpha = if (ctl.canRedo) 1f else 0.35f
        bpmChip.text = "%.0f BPM · %d/%d".format(ctl.project.bpm, ctl.project.beatPerBar, ctl.project.beatUnit)
        roll.invalidate(); lane.invalidate()
    }

    override fun onSelectionChanged() { roll.invalidate(); lane.invalidate(); if (propsHolder.visibility == View.VISIBLE) props.rebuild() }

    override fun onPlanReady() {
        roll.invalidate()
        if (propsHolder.visibility == View.VISIBLE) props.rebuild()
        onRenderState()
    }

    override fun onRenderState() {
        statusBar.progress = (ctl.renderProgress * 1000).toInt()
        statusBar.visibility = if (ctl.rendering) View.VISIBLE else View.INVISIBLE
        val missing = ctl.plan?.missing?.size ?: 0
        statusView.text = when {
            ctl.voicebankLoading -> "● " + t("loading_voice")
            ctl.rendering -> "● " + t("rendering") + " ${(ctl.renderProgress * 100).toInt()}%  ✕"
            ctl.renderError != null -> "⚠ " + ctl.renderError
            missing > 0 -> "⚠ $missing ${t("missing_samples")}"
            else -> "✓ " + t("ready")
        }
        statusView.setTextColor(when { ctl.rendering -> Theme.warn; ctl.renderError != null || missing > 0 -> Theme.error; else -> Theme.ok })
        updateTime()
    }

    override fun onVoiceChanged() {
        val vb = ctl.voicebank
        voiceName.text = when { ctl.voicebankLoading -> t("loading_voice"); vb == null -> t("no_voice"); else -> vb.name }
        voiceLang.text = vb?.let { (it.language ?: "?").uppercase() + " · ${it.otos.size} ${t("aliases")}" } ?: t("need_voice")
        phonemizerChip.text = (PhonemizerRegistry.byId(ctl.project.phonemizerId)?.tag ?: "—") + " ▾"
        phonemizerChip.visibility = if (vb != null) View.VISIBLE else View.GONE
        avatar.setImageDrawable(null)
        val file = vb?.avatarFile()
        if (file != null) app.io.execute {
            val bmp = try { BitmapFactory.decodeFile(file.path) } catch (e: Throwable) { null }
            app.runOnMain { if (bmp != null && ctl.voicebank === vb) avatar.setImageBitmap(bmp) }
        } else avatar.setImageDrawable(IconDrawable(Icon.VOICE, Theme.text2, Ui.dp(c, 24f)))
        onRenderState()
    }

    override fun onMessage(msg: String) { Ui.toast(c, msg) }

    // ---------------- actions ----------------
    private fun preview(n: Note) {
        if (n.id == -1L) {
            val vb = ctl.voicebank ?: return
            val p = com.vocabr.core.project.Project(); p.bpm = ctl.project.bpm; p.phonemizerId = ctl.project.phonemizerId
            p.addNote(0, 480, n.tone, n.lyric)
            app.renderHandler.post {
                try {
                    val plan = com.vocabr.core.render.RenderPlanner.plan(p, vb, PhonemizerRegistry.create(p.phonemizerId))
                    val r = app.engine.render(plan)
                    if (r.samples.isNotEmpty()) app.runOnMain { ctl.player.play(r.samples, r.startMs, r.startMs) }
                } catch (e: Exception) {}
            }
        } else ctl.previewNotes(setOf(n.id))
    }

    fun editLyric(n: Note) {
        Ui.prompt(c, t("edit_lyric"), n.lyric, message = t("lyrics_hint")) { s -> if (s.isNotBlank()) ctl.setLyrics(n, s) }
    }

    private fun noteMenu(n: Note) {
        val items = listOf(t("edit_lyric"), t("play_note"), t("properties"), t("copy"), t("delete"))
        Ui.choose(c, "${n.lyric} · ${MusicMath.toneName(n.tone)}", items) { i ->
            when (i) {
                0 -> editLyric(n)
                1 -> ctl.previewNotes(setOf(n.id))
                2 -> { if (propsHolder.visibility != View.VISIBLE) toggleProps() else props.rebuild() }
                3 -> ctl.copySelected()
                4 -> ctl.deleteSelected()
            }
        }
    }

    private fun pickPhonemizer() {
        val vb = ctl.voicebank ?: return
        val rec = PhoneticSystemDetector.analyze(vb)
        val all = PhonemizerRegistry.all
        val labels = all.map { it.tag + " — " + it.name + if (it.id == rec.phonemizerId) "  ★ ${t("recommended")}" else "" }
        Ui.choose(c, t("phonemizer") + " (${t("detected")}: ${rec.system})", labels, all.indexOfFirst { it.id == ctl.project.phonemizerId }) { i ->
            ctl.setPhonemizer(all[i].id)
        }
    }

    private fun pickQuantize() {
        Ui.choose(c, t("quantize"), QUANTS.map { it.first }, QUANTS.indexOfFirst { it.second == roll.quantize }) { i ->
            roll.quantize = QUANTS[i].second; refreshTools()
        }
    }

    private fun editTempo() {
        val box = Ui.vertical(c, Ui.dp(c, 20f))
        val bpm = Ui.edit(c, "%.1f".format(ctl.project.bpm), "BPM", true)
        val beats = Ui.edit(c, ctl.project.beatPerBar.toString(), "4", true)
        val unit = Ui.edit(c, ctl.project.beatUnit.toString(), "4", true)
        box.addView(Ui.text(c, t("bpm"), 13f, Theme.text2)); box.addView(bpm, Ui.lp())
        box.addView(Ui.text(c, t("beats_per_bar"), 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 10f), 0, 0) }); box.addView(beats, Ui.lp())
        box.addView(Ui.text(c, t("beat_unit"), 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 10f), 0, 0) }); box.addView(unit, Ui.lp())
        Ui.dialog(c).setTitle(t("tempo_meter")).setView(box).setPositiveButton(t("ok")) { _, _ ->
            bpm.text.toString().replace(',', '.').toDoubleOrNull()?.let { if (it != ctl.project.bpm) ctl.setBpm(it) }
            val b = beats.text.toString().toIntOrNull() ?: ctl.project.beatPerBar
            val u = unit.text.toString().toIntOrNull()?.takeIf { it in listOf(1, 2, 4, 8, 16) } ?: ctl.project.beatUnit
            if (b != ctl.project.beatPerBar || u != ctl.project.beatUnit) ctl.setMeter(b, u)
        }.setNegativeButton(t("cancel"), null).show()
    }

    private fun volumeDialog() {
        val box = Ui.vertical(c, Ui.dp(c, 20f))
        box.addView(Ui.slider(c, t("volume") + " (%)", 0.0, 100.0, ctl.player.volume * 100.0, 1.0, onChange = { v -> ctl.player.setTrackVolume((v / 100).toFloat()) }))
        box.addView(Ui.slider(c, t("volume") + " (dB, mix)", -24.0, 6.0, ctl.project.trackVolume, 0.5, { "%.1f dB".format(it) }, onChange = { v -> ctl.project.trackVolume = v }, onCommit = { ctl.beginEdit(); ctl.commit() }))
        Ui.dialog(c).setTitle(t("volume")).setView(box).setPositiveButton(t("ok"), null).show()
    }

    private fun saveProject() {
        try { ctl.save(); Ui.toast(c, t("saved")) } catch (e: Exception) { Ui.toast(c, (e.message ?: "erro")) }
    }

    private fun overflow(anchor: View) {
        val items = listOf(t("new_project"), t("open_project"), t("save_as"), t("export_project"), t("import_midi_ust"), t("export_wav"),
            t("play_selection"), t("select_all"), t("tempo_meter"), t("library"), t("settings"))
        Ui.choose(c, ctl.project.name, items) { i ->
            when (i) {
                0 -> act.confirmUnsaved { ctl.newProject() }
                1 -> act.confirmUnsaved { act.showOpenProject() }
                2 -> Ui.prompt(c, t("save_as"), ctl.project.name) { name -> ctl.rename(name); try { ctl.save(File(app.projectsDir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".vocabr")); Ui.toast(c, t("saved")) } catch (e: Exception) { Ui.toast(c, e.message ?: "") } }
                3 -> act.exportProjectFile()
                4 -> act.confirmUnsaved { act.pickImportFile() }
                5 -> act.exportWav()
                6 -> if (ctl.selection.isNotEmpty()) ctl.previewNotes(ctl.selection.toSet())
                7 -> ctl.select(ctl.project.notes.map { it.id })
                8 -> editTempo()
                9 -> act.openLibrary(pick = true)
                10 -> act.openSettings()
            }
        }
    }

    fun showPhonemeDialog(ph: RPhoneme) {
        val note = ctl.project.notes.firstOrNull { it.id == ph.note.id } ?: return
        val vb = ctl.voicebank
        val ov = note.override(ph.index)
        val box = Ui.vertical(c, Ui.dp(c, 18f))
        val oto = ph.oto
        box.addView(Ui.text(c, if (oto != null) "${oto.set.ifEmpty { "/" }}/${oto.wav}\noffset ${oto.offset} · consonant ${oto.consonant} · cutoff ${oto.cutoff} · pre ${oto.preutter} · ovl ${oto.overlap}"
            else "⚠ ${ph.error ?: t("missing")}", 12f, if (oto != null) Theme.text2 else Theme.error))
        box.addView(Ui.text(c, t("alias") + " (${ph.rawPhoneme})", 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 10f), 0, 0) })
        val alias = Ui.edit(c, ov?.phoneme ?: ph.phoneme)
        box.addView(alias, Ui.lp())
        val sugBox = Ui.horizontal(c)
        fun refreshSug() {
            sugBox.removeAllViews()
            val list = vb?.suggestions(alias.text.toString().substringAfterLast(' '), 40)?.take(30) ?: emptyList()
            for (s in list) sugBox.addView(Ui.chip(c, s) { alias.setText(s); alias.setSelection(s.length) }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { setMargins(Ui.dp(c, 3f), Ui.dp(c, 3f), Ui.dp(c, 3f), Ui.dp(c, 3f)) })
        }
        box.addView(Ui.text(c, t("suggestions"), 11f, Theme.text3).apply { setPadding(0, Ui.dp(c, 6f), 0, 0) })
        box.addView(HorizontalScrollView(c).apply { addView(sugBox) }, Ui.lp())
        alias.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { refreshSug() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        refreshSug()
        val off = Ui.edit(c, (ov?.offset ?: 0).toString(), "0", true)
        val pre = Ui.edit(c, (ov?.preutterDelta ?: 0.0).toString(), "0", true)
        val ovl = Ui.edit(c, (ov?.overlapDelta ?: 0.0).toString(), "0", true)
        for ((label, e) in listOf(t("offset_ticks") to off, t("preutter_delta") to pre, t("overlap_delta") to ovl)) {
            box.addView(Ui.text(c, label, 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 8f), 0, 0) }); box.addView(e, Ui.lp())
        }
        Ui.dialog(c).setTitle(t("phoneme_editor") + " · ${note.lyric} #${ph.index + 1}").setView(Ui.scroll(c, box))
            .setPositiveButton(t("ok")) { _, _ ->
                ctl.beginEdit()
                val o = note.getOrCreateOverride(ph.index)
                val a = alias.text.toString().trim()
                o.phoneme = if (a.isEmpty() || a == ph.rawPhoneme) null else a
                o.offset = off.text.toString().toDoubleOrNull()?.toInt()?.takeIf { it != 0 }
                o.preutterDelta = pre.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it != 0.0 }
                o.overlapDelta = ovl.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it != 0.0 }
                note.overrides.removeAll { it.isEmpty }
                ctl.commit()
            }
            .setNeutralButton(t("reset")) { _, _ -> ctl.beginEdit(); note.overrides.removeAll { it.index == ph.index }; ctl.commit() }
            .setNegativeButton(t("cancel"), null).show()
    }

    companion object {
        val QUANTS = listOf("1/4" to 480, "1/8" to 240, "1/12" to 160, "1/16" to 120, "1/24" to 80, "1/32" to 60, "1/64" to 30, I18n.t("quantize_off") to 1)
    }
}
