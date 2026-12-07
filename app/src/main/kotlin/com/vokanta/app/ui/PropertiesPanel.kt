package com.vokanta.app.ui

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.vokanta.app.EditorController
import com.vokanta.app.I18n
import com.vokanta.app.t
import com.vokanta.core.music.MusicMath
import com.vokanta.core.project.Note
import com.vokanta.core.render.RPhoneme

/** Expandable vocal properties of the selected notes + phoneme editor. */
class PropertiesPanel(val c: Context, val ctl: EditorController, val onChanged: () -> Unit, val onEditPhoneme: (RPhoneme) -> Unit) {
    val content = Ui.vertical(c, Ui.dp(c, 14f))
    val view: ScrollView = ScrollView(c).apply {
        addView(content)
        background = Theme.rounded(Theme.panel, Theme.dp(c, 18f), Theme.stroke, 1)
    }
    private var editing = false
    private var open = HashSet<String>(listOf("note", "expression", "phonemes"))

    fun rebuild() {
        content.removeAllViews()
        val notes = ctl.selectedNotes()
        content.addView(Ui.title(c, t("properties")))
        if (notes.isEmpty()) {
            content.addView(Ui.text(c, t("select_note_hint"), 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 10f), 0, 0) })
            return
        }
        val n = notes.first()
        if (notes.size > 1) content.addView(Ui.text(c, I18n.f("selected_n", notes.size), 13f, Theme.text2))
        fun apply(block: (Note) -> Unit) {
            if (!editing) { ctl.beginEdit(); editing = true }
            notes.forEach(block); onChanged()
        }
        val commit = { if (editing) { editing = false; ctl.commit() } }

        section("note", t("note")) {
            addView(Ui.horizontal(c) {
                addView(Ui.button(c, "${t("lyric")}: ${n.lyric}") { onEditLyric(n) }, Ui.lp(0, Ui.WRAP, 1f))
                addView(Ui.button(c, t("play_note"), icon = Icon.PLAY) { ctl.previewNotes(notes.map { it.id }.toSet()) }.apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = Ui.dp(c, 8f)
                })
            })
            addView(Ui.button(c, "${t("phonetic_hint")}: ${n.phoneticHint ?: "—"}") {
                Ui.prompt(c, t("phonetic_hint"), n.phoneticHint ?: "", "ex.: か / r iy d") { s ->
                    ctl.beginEdit(); notes.forEach { it.phoneticHint = s.trim().ifEmpty { null } }; ctl.commit(); rebuild()
                }
            }.apply { setPadding(paddingLeft, paddingTop, paddingRight, paddingBottom) }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.horizontal(c) {
                addView(Ui.text(c, "${t("tone")}: ${MusicMath.toneName(n.tone)}", 14f), Ui.lp(0, Ui.WRAP, 1f))
                addView(Ui.iconButton(c, Icon.CHEVRON_DOWN, "-1") { ctl.beginEdit(); notes.forEach { it.tone = (it.tone - 1).coerceAtLeast(Viewport.MIN_TONE) }; ctl.commit(); rebuild() })
                addView(Ui.iconButton(c, Icon.CHEVRON_UP, "+1") { ctl.beginEdit(); notes.forEach { it.tone = (it.tone + 1).coerceAtMost(Viewport.MAX_TONE) }; ctl.commit(); rebuild() })
            }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.slider(c, "${t("duration")} (ticks)", 15.0, 3840.0, n.duration.toDouble(), 15.0, { "%.0f".format(it) },
                { v -> apply { it.duration = v.toInt() } }, commit))
        }
        section("expression", t("expression")) {
            addView(Ui.slider(c, t("velocity"), 0.0, 200.0, n.velocity, 1.0, onChange = { v -> apply { it.velocity = v } }, onCommit = commit))
            addView(Ui.slider(c, t("volume"), 0.0, 200.0, n.volume, 1.0, onChange = { v -> apply { it.volume = v } }, onCommit = commit))
            addView(Ui.slider(c, t("modulation"), 0.0, 100.0, n.modulation, 1.0, onChange = { v -> apply { it.modulation = v } }, onCommit = commit))
            addView(Ui.slider(c, t("gender"), -100.0, 100.0, n.gender, 1.0, onChange = { v -> apply { it.gender = v } }, onCommit = commit))
            addView(Ui.slider(c, t("breathiness"), 0.0, 100.0, n.breathiness, 1.0, onChange = { v -> apply { it.breathiness = v } }, onCommit = commit))
            addView(Ui.slider(c, t("attack"), 0.0, 200.0, n.attack, 1.0, onChange = { v -> apply { it.attack = v } }, onCommit = commit))
            addView(Ui.slider(c, t("decay"), 0.0, 100.0, n.decay, 1.0, onChange = { v -> apply { it.decay = v } }, onCommit = commit))
        }
        section("vibrato", t("vibrato")) {
            val vib = n.vibrato
            addView(Ui.switch(c, t("vibrato"), vib.enabled) { on ->
                ctl.beginEdit(); notes.forEach { it.vibrato.length = if (on) 75.0 else 0.0 }; ctl.commit(); rebuild()
            })
            if (vib.enabled) {
                addView(Ui.slider(c, t("vib_start"), 0.0, 95.0, 100 - vib.length, 1.0, onChange = { v -> apply { it.vibrato.length = 100 - v } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_depth"), 5.0, 200.0, vib.depth, 1.0, onChange = { v -> apply { it.vibrato.depth = v } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_period"), 50.0, 500.0, vib.period, 5.0, onChange = { v -> apply { it.vibrato.period = v } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_in"), 0.0, 100.0, vib.fadeIn, 1.0, onChange = { v -> apply { it.vibrato.fadeIn = v; it.vibrato.fadeOut = minOf(it.vibrato.fadeOut, 100 - v) } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_out"), 0.0, 100.0, vib.fadeOut, 1.0, onChange = { v -> apply { it.vibrato.fadeOut = v; it.vibrato.fadeIn = minOf(it.vibrato.fadeIn, 100 - v) } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_shift"), 0.0, 100.0, vib.shift, 1.0, onChange = { v -> apply { it.vibrato.shift = v } }, onCommit = commit))
                addView(Ui.slider(c, t("vib_intensity"), -100.0, 100.0, vib.volLink, 1.0, onChange = { v -> apply { it.vibrato.volLink = v } }, onCommit = commit))
            }
        }
        section("pitch", t("pitch")) {
            addView(Ui.switch(c, t("auto_portamento"), n.pitchAuto) { on -> ctl.beginEdit(); notes.forEach { it.pitchAuto = on }; ctl.commit() })
            addView(Ui.button(c, t("reset_pitch"), icon = Icon.CURVE) {
                ctl.beginEdit(); notes.forEach { it.pitchPoints.clear(); it.pitchAuto = true }
                ctl.track.pitd.reset(notes.minOf { it.position }, notes.maxOf { it.end }); ctl.commit(); rebuild()
            }, Ui.lp().apply { topMargin = Ui.dp(c, 6f) })
        }
        section("phonemes", t("phoneme_editor")) {
            val plan = ctl.plan
            val phs = plan?.phonemes?.filter { it.note.id == n.id } ?: emptyList()
            if (ctl.voicebank == null) addView(Ui.text(c, t("need_voice"), 13f, Theme.warn))
            for (ph in phs) addView(phonemeRow(ph))
            addView(Ui.horizontal(c) {
                addView(Ui.button(c, t("recalculate"), icon = Icon.PHONEME) { ctl.schedulePlan(0) }, Ui.lp(0, Ui.WRAP, 1f))
                addView(Ui.button(c, t("reset")) {
                    ctl.beginEdit(); notes.forEach { it.overrides.clear() }; ctl.commit()
                }.apply { }, Ui.lp(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(c, 8f) })
            }, Ui.lp().apply { topMargin = Ui.dp(c, 6f) })
        }
    }

    var onEditLyric: (Note) -> Unit = {}

    private fun phonemeRow(ph: RPhoneme): View = Ui.horizontal(c) {
        background = Theme.button(c, Theme.panel2, Theme.dp(c, 10f))
        setPadding(Ui.dp(c, 10f), Ui.dp(c, 8f), Ui.dp(c, 10f), Ui.dp(c, 8f))
        val oto = ph.oto
        addView(Ui.vertical(c) {
            addView(Ui.text(c, ph.phoneme, 15f, if (ph.hasError) Theme.error else Theme.text, true))
            val info = if (oto != null) "${oto.set.ifEmpty { "/" }}/${oto.wav} · pre ${"%.0f".format(ph.preutter)} · ovl ${"%.0f".format(ph.overlap)} ms"
            else (ph.error ?: t("missing"))
            addView(Ui.text(c, info, 11f, if (ph.hasError) Theme.error else Theme.text3))
        }, Ui.lp(0, Ui.WRAP, 1f))
        addView(Ui.text(c, "✎", 18f, Theme.text2))
        setOnClickListener { onEditPhoneme(ph) }
    }.also { it.layoutParams = Ui.lp().apply { topMargin = Ui.dp(c, 6f) } }

    private fun section(key: String, title: String, body: LinearLayout.() -> Unit) {
        val isOpen = key in open
        val header = Ui.horizontal(c) {
            setPadding(0, Ui.dp(c, 12f), 0, Ui.dp(c, 4f))
            addView(Ui.text(c, title, 15f, Theme.text, true), Ui.lp(0, Ui.WRAP, 1f))
            addView(android.widget.ImageView(c).apply { setImageDrawable(IconDrawable(if (isOpen) Icon.CHEVRON_UP else Icon.CHEVRON_DOWN, Theme.text2, Ui.dp(c, 20f))) })
            setOnClickListener { if (key in open) open.remove(key) else open.add(key); rebuild() }
        }
        content.addView(header, Ui.lp())
        if (isOpen) content.addView(Ui.vertical(c) { body() }, Ui.lp())
        content.addView(View(c).apply { setBackgroundColor(Theme.stroke) }, Ui.lp(Ui.MATCH, 1).apply { topMargin = Ui.dp(c, 6f) })
    }
}
