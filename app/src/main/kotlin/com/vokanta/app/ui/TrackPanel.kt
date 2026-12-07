package com.vokanta.app.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vokanta.app.EditorController
import com.vokanta.app.I18n
import com.vokanta.app.MainActivity
import com.vokanta.app.t
import com.vokanta.core.phonemizer.PhoneticSystemDetector
import com.vokanta.core.phonemizer.PhonemizerRegistry
import com.vokanta.core.project.Track

/**
 * Track list above the piano roll: one row per track with avatar, voice, phonemizer, resampler,
 * mute / solo / volume and a menu (change voice, rename, move, duplicate, delete); "+ Add track" at the end.
 * Tapping a row makes it the track edited in the piano roll. The handle below resizes / collapses the list.
 */
class TrackPanel(val act: MainActivity, val ctl: EditorController) {
    private val c = act
    private val app = ctl.app
    private val list = Ui.vertical(c)
    private val scroll = ScrollView(c).apply { addView(list); isVerticalScrollBarEnabled = true }
    private val avatars = HashMap<String, Bitmap?>()
    private var expanded = true
    private var heightPx = -1
    private val rowH = Ui.dp(c, 64f)
    private lateinit var handleLabel: TextView

    val view: LinearLayout = Ui.vertical(c) {
        setBackgroundColor(Theme.panel)
        addView(scroll, Ui.lp(Ui.MATCH, Ui.WRAP))
        addView(handle(), Ui.lp(Ui.MATCH, Ui.dp(c, 22f)))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun handle(): View = Ui.horizontal(c) {
        gravity = Gravity.CENTER
        setBackgroundColor(Theme.bg)
        handleLabel = Ui.text(c, "", 11f, Theme.text3)
        addView(View(c).apply { background = Theme.rounded(Theme.panel3, Theme.dp(c, 3f)) }, LinearLayout.LayoutParams(Ui.dp(c, 36f), Ui.dp(c, 5f)))
        addView(handleLabel.apply { setPadding(Ui.dp(c, 10f), 0, 0, 0) })
        var downY = 0f; var startH = 0; var moved = false
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startH = scroll.height; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downY
                    if (Math.abs(dy) > Ui.dp(c, 6f)) moved = true
                    if (moved) {
                        expanded = true
                        val maxH = (c.resources.displayMetrics.heightPixels * 0.55f).toInt()
                        heightPx = (startH + dy).toInt().coerceIn(rowH, maxH)
                        applyHeight(); rebuild()
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) { expanded = !expanded; rebuild() }
            }
            true
        }
    }

    private fun applyHeight() {
        val lp = scroll.layoutParams as LinearLayout.LayoutParams
        lp.height = if (!expanded) Ui.WRAP else if (heightPx > 0) heightPx else Ui.WRAP
        if (expanded && heightPx <= 0) {
            val maxH = (c.resources.displayMetrics.heightPixels * 0.30f).toInt()
            val want = ctl.project.tracks.size * (rowH + Ui.dp(c, 18f)) + Ui.dp(c, 52f)
            lp.height = if (want < maxH) Ui.WRAP else maxH
        }
        scroll.layoutParams = lp
    }

    fun rebuild() {
        list.removeAllViews()
        val tracks = ctl.project.tracks
        val shown = if (expanded) tracks else listOf(ctl.track)
        for (t in shown) list.addView(row(t), Ui.lp().apply { setMargins(Ui.dp(c, 6f), Ui.dp(c, 3f), Ui.dp(c, 6f), Ui.dp(c, 3f)) })
        if (expanded) list.addView(Ui.horizontal(c) {
            gravity = Gravity.CENTER
            background = Theme.button(c, Color.TRANSPARENT, Theme.dp(c, 12f))
            addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.PLUS, Theme.text, Ui.dp(c, 20f))) })
            addView(Ui.text(c, t("add_track"), 15f, Theme.text, true).apply { setPadding(Ui.dp(c, 8f), 0, 0, 0) })
            setOnClickListener { ctl.addTrack() }
            contentDescription = t("add_track")
        }, Ui.lp(Ui.MATCH, Ui.dp(c, 46f)))
        handleLabel.text = if (expanded) "" else I18n.f("n_tracks", tracks.size) + " ▾"
        applyHeight()
    }

    private fun row(tr: Track): View {
        val active = tr.id == ctl.track.id
        val vb = ctl.voicebankOf(tr)
        val color = Palette.color(tr.color)
        return Ui.horizontal(c) {
            background = if (active) Theme.rounded(Theme.panel3, Theme.dp(c, 14f), Theme.withAlpha(color, 200), Ui.dp(c, 1.5f))
                else Theme.button(c, Theme.panel2, Theme.dp(c, 14f))
            minimumHeight = rowH
            setPadding(0, Ui.dp(c, 6f), Ui.dp(c, 4f), Ui.dp(c, 6f))
            addView(View(c).apply { background = Theme.rounded(color, Theme.dp(c, 2f)) }, LinearLayout.LayoutParams(Ui.dp(c, 4f), rowH - Ui.dp(c, 14f)).apply { leftMargin = Ui.dp(c, 6f) })
            // avatar + voice name
            addView(Ui.vertical(c) {
                gravity = Gravity.CENTER_HORIZONTAL
                val img = ImageView(c).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                    background = Theme.rounded(Theme.panel, Theme.dp(c, 20f))
                }
                if (tr.isAudio) img.setImageDrawable(IconDrawable(Icon.WAVE, Theme.text2, Ui.dp(c, 22f))) else setAvatar(img, vb)
                addView(img, LinearLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f)))
                addView(Ui.text(c, if (tr.isAudio) "WAV" else vb?.name ?: (if (tr.voicebankId != null && ctl.voicebankLoading) "…" else t("no_voice_short")), 9f, Theme.text2).apply {
                    setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = Ui.dp(c, 64f); gravity = Gravity.CENTER
                })
                setOnClickListener { if (!tr.isAudio) { ctl.selectTrack(tr); act.openLibrary(pick = true) } }
            }, LinearLayout.LayoutParams(Ui.dp(c, 66f), Ui.WRAP))
            // name, phonemizer, resampler
            addView(Ui.vertical(c) {
                addView(Ui.horizontal(c) {
                    addView(View(c).apply { background = Theme.rounded(color, Theme.dp(c, 3f)) }, LinearLayout.LayoutParams(Ui.dp(c, 12f), Ui.dp(c, 12f)))
                    addView(Ui.text(c, tr.name, 15f, Theme.text, true).apply {
                        setPadding(Ui.dp(c, 6f), 0, 0, 0); setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                })
                if (tr.isAudio) addView(Ui.text(c, "♪ " + t("audio_track") + " · %+.1f dB".format(tr.volume), 12f, Theme.text2).apply { setPadding(0, Ui.dp(c, 3f), 0, 0) })
                else addView(Ui.horizontal(c) {
                    setPadding(0, Ui.dp(c, 3f), 0, 0)
                    addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.PHONEME, Theme.text2, Ui.dp(c, 14f))) })
                    addView(Ui.text(c, (PhonemizerRegistry.byId(tr.phonemizerId)?.tag ?: "—") + " ▾", 12f, Theme.text2).apply {
                        setPadding(Ui.dp(c, 4f), 0, Ui.dp(c, 10f), 0)
                        setOnClickListener { pickPhonemizer(tr) }
                    })
                    addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.WAVE, Theme.text3, Ui.dp(c, 14f))) })
                    addView(Ui.text(c, "PSOLA · %+.1f dB".format(tr.volume), 11f, Theme.text3).apply { setPadding(Ui.dp(c, 4f), 0, 0, 0); setSingleLine(true) })
                })
            }, Ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = Ui.dp(c, 4f) })
            // controls
            addView(toggle("M", tr.mute, Theme.warn, t("mute")) { ctl.setTrackMute(tr, !tr.mute) })
            addView(toggle("S", tr.solo, Theme.ok, t("solo")) { ctl.setTrackSolo(tr, !tr.solo) })
            addView(Ui.iconButton(c, Icon.SLIDERS, t("volume"), 38f, Theme.text2) { volumeDialog(tr) })
            addView(Ui.iconButton(c, Icon.MORE, t("track_menu"), 38f, Theme.text2) { menu(tr) })
            setOnClickListener { ctl.selectTrack(tr) }
            contentDescription = tr.name
        }
    }

    private fun toggle(label: String, on: Boolean, onColor: Int, desc: String, click: () -> Unit) = TextView(c).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        setTextColor(if (on) Color.parseColor("#1B1B1F") else Theme.text2)
        background = Theme.button(c, if (on) onColor else Theme.panel, Theme.dp(c, 8f))
        layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 30f), Ui.dp(c, 30f)).apply { setMargins(Ui.dp(c, 2f), 0, Ui.dp(c, 2f), 0) }
        contentDescription = desc
        setOnClickListener { click() }
    }

    private fun setAvatar(img: ImageView, vb: com.vokanta.core.voicebank.Voicebank?) {
        val fallback = IconDrawable(Icon.VOICE, Theme.text2, Ui.dp(c, 22f))
        if (vb == null) { img.setImageDrawable(fallback); return }
        if (avatars.containsKey(vb.id)) { avatars[vb.id]?.let { img.setImageBitmap(it) } ?: img.setImageDrawable(fallback); return }
        img.setImageDrawable(fallback)
        val f = vb.avatarFile() ?: run { avatars[vb.id] = null; return }
        app.io.execute {
            val bmp = try { BitmapFactory.decodeFile(f.path) } catch (e: Throwable) { null }
            app.runOnMain { avatars[vb.id] = bmp; if (bmp != null) img.setImageBitmap(bmp) }
        }
    }

    private fun pickPhonemizer(tr: Track) {
        ctl.selectTrack(tr)
        val vb = ctl.voicebankOf(tr) ?: run { Ui.toast(c, t("need_voice")); return }
        val rec = PhoneticSystemDetector.analyze(vb)
        val all = PhonemizerRegistry.all
        val labels = all.map { it.tag + " — " + it.name + if (it.id == rec.phonemizerId) "  ★ ${t("recommended")}" else "" }
        Ui.choose(c, t("phonemizer") + " (${t("detected")}: ${rec.system})", labels, all.indexOfFirst { it.id == tr.phonemizerId }) { i -> ctl.setPhonemizer(all[i].id) }
    }

    private fun volumeDialog(tr: Track) {
        val box = Ui.vertical(c, Ui.dp(c, 20f))
        box.addView(Ui.slider(c, t("volume") + " (dB)", -24.0, 6.0, tr.volume, 0.5, { "%+.1f dB".format(it) },
            onChange = { v -> ctl.setTrackVolume(tr, v, false) }, onCommit = { ctl.setTrackVolume(tr, tr.volume, true) }))
        Ui.dialog(c).setTitle(tr.name).setView(box).setPositiveButton(t("ok"), null).show()
    }

    private fun menu(tr: Track) {
        val items = listOf(t("change_voice"), t("rename"), t("move_up"), t("move_down"), t("duplicate_track"), t("delete_track"))
        Ui.choose(c, tr.name, items) { i ->
            when (i) {
                0 -> { ctl.selectTrack(tr); act.openLibrary(pick = true) }
                1 -> Ui.prompt(c, t("rename"), tr.name) { ctl.renameTrack(tr, it) }
                2 -> ctl.moveTrack(tr, -1)
                3 -> ctl.moveTrack(tr, 1)
                4 -> ctl.duplicateTrack(tr)
                5 -> if (ctl.project.tracks.size <= 1) Ui.toast(c, t("last_track")) else
                    Ui.confirm(c, t("delete_track"), tr.name, t("delete")) { ctl.deleteTrack(tr) }
            }
        }
    }
}

object Palette {
    private val colors = intArrayOf(
        Color.parseColor("#FF7A66"), Color.parseColor("#7AA7FF"), Color.parseColor("#6BD39B"), Color.parseColor("#FFC062"),
        Color.parseColor("#C08BFF"), Color.parseColor("#5FD3E0"), Color.parseColor("#FF8AC4"), Color.parseColor("#B8D86B"),
    )
    fun color(i: Int) = colors[((i % colors.size) + colors.size) % colors.size]
}
