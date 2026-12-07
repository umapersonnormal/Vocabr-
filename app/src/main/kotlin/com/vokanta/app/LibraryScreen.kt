package com.vokanta.app

import android.graphics.BitmapFactory
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.vokanta.app.ui.Icon
import com.vokanta.app.ui.IconDrawable
import com.vokanta.app.ui.Theme
import com.vokanta.app.ui.Ui
import com.vokanta.core.phonemizer.PhoneticSystemDetector
import com.vokanta.core.voicebank.Voicebank
import java.io.File

/** Installed voicebanks: import (ZIP / folder), details, selection, deletion. */
class LibraryScreen(val act: MainActivity, val pick: Boolean) {
    private val c = act
    private val app = act.app
    private val list = Ui.vertical(c)
    val root = Ui.vertical(c) {
        setBackgroundColor(Theme.bg)
        addView(Ui.horizontal(c, Ui.dp(c, 6f)) {
            setBackgroundColor(Theme.panel)
            addView(Ui.iconButton(c, Icon.BACK, t("close")) { act.handleBack() })
            addView(Ui.title(c, t("library")), Ui.lp(0, Ui.WRAP, 1f))
        })
        addView(Ui.horizontal(c, Ui.dp(c, 12f)) {
            addView(Ui.button(c, t("import_zip"), true, Icon.DOWNLOAD) { act.pickVoicebankZip() }, Ui.lp(0, Ui.WRAP, 1f))
            addView(View(c), LinearLayout.LayoutParams(Ui.dp(c, 10f), 1))
            addView(Ui.button(c, t("import_folder"), false, Icon.FOLDER) { act.pickVoicebankFolder() }, Ui.lp(0, Ui.WRAP, 1f))
        })
        addView(Ui.text(c, app.libraryDir.path, 11f, Theme.text3).apply { setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 14f), Ui.dp(c, 6f)) })
        addView(Ui.scroll(c, list.apply { setPadding(Ui.dp(c, 12f), 0, Ui.dp(c, 12f), Ui.dp(c, 12f)) }), Ui.lp(Ui.MATCH, 0, 1f))
    }

    init { refresh() }

    private fun refresh() {
        list.removeAllViews()
        val dirs = app.libraryEntries()
        if (dirs.isEmpty()) { list.addView(Ui.text(c, t("library_empty"), 14f, Theme.text2).apply { setPadding(Ui.dp(c, 6f), Ui.dp(c, 20f), Ui.dp(c, 6f), 0) }); return }
        for (dir in dirs) {
            val id = app.idOf(dir)
            val name = Ui.text(c, dir.name, 16f, Theme.text, true)
            val sub = Ui.text(c, t("loading_voice"), 12f, Theme.text2)
            val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = Theme.rounded(Theme.panel3, Theme.dp(c, 24f)); clipToOutline = true
                setImageDrawable(IconDrawable(Icon.VOICE, Theme.text2, Ui.dp(c, 24f))) }
            val row = Ui.horizontal(c, Ui.dp(c, 12f)) {
                background = Theme.button(c, Theme.panel, Theme.dp(c, 16f))
                addView(img, LinearLayout.LayoutParams(Ui.dp(c, 48f), Ui.dp(c, 48f)))
                addView(Ui.vertical(c) { setPadding(Ui.dp(c, 12f), 0, 0, 0); addView(name); addView(sub) }, Ui.lp(0, Ui.WRAP, 1f))
                if (act.ctl.voicebank?.id == id) addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.CHECK, Theme.ok, Ui.dp(c, 22f))) })
            }
            list.addView(row, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            app.io.execute {
                val vb = try { app.loadVoicebank(id) } catch (e: Throwable) { null }
                val bmp = vb?.avatarFile()?.let { try { BitmapFactory.decodeFile(it.path) } catch (e: Throwable) { null } }
                val rep = vb?.let { PhoneticSystemDetector.analyze(it) }
                app.runOnMain {
                    if (vb == null) { sub.text = t("import_failed"); sub.setTextColor(Theme.error); return@runOnMain }
                    name.text = vb.name
                    sub.text = "${rep?.system} · ${(vb.language ?: "?").uppercase()} · ${vb.otos.size} ${t("aliases")}" + if (vb.errors.isNotEmpty()) " · ⚠ ${vb.errors.size}" else ""
                    if (bmp != null) img.setImageBitmap(bmp)
                    row.setOnClickListener { details(vb) }
                }
            }
        }
    }

    private fun details(vb: Voicebank) {
        val rep = PhoneticSystemDetector.analyze(vb)
        val box = Ui.vertical(c, Ui.dp(c, 18f))
        fun line(k: String, v: String?) { if (!v.isNullOrBlank()) box.addView(Ui.text(c, "$k: $v", 13f, Theme.text2).apply { setPadding(0, Ui.dp(c, 2f), 0, Ui.dp(c, 2f)) }) }
        line(t("author"), vb.author); line(t("voice"), vb.voice); line("Web", vb.web); line(t("language"), vb.language?.uppercase())
        line(t("phonetic_system"), "${rep.system} — ${rep.explanation} (CV ${rep.cvCount}, VCV ${rep.vcvCount}, VC ${rep.vcCount}, ARPA ${rep.arpaCount})")
        val wavs = vb.otos.map { it.file }.toSet().size
        line(t("samples"), "$wavs · ${vb.otos.size} ${t("aliases")}")
        line(t("oto_sets"), vb.otoSets.joinToString { it.name.ifEmpty { "/" } + " (${it.otos.size})" })
        line("Encoding", vb.textFileEncoding.name())
        val sb = vb.subbanks.filter { it.prefix.isNotEmpty() || it.suffix.isNotEmpty() || it.toneRanges.isNotEmpty() }
        if (sb.isNotEmpty()) line(t("subbanks"), sb.joinToString("; ") { "${it.color.ifEmpty { "main" }} ${it.prefix}…${it.suffix} [${it.toneRanges.joinToString(",")}]" })
        // the author's terms of use: shown first, the app does not grant any right over the voicebank
        box.addView(Ui.section(c, t("voice_terms")))
        box.addView(Ui.text(c, t("voice_terms_notice"), 12f, Theme.warn))
        for ((file, text) in vb.termsFiles) {
            box.addView(Ui.text(c, file, 12f, Theme.text2).apply { setPadding(0, Ui.dp(c, 8f), 0, 0) })
            box.addView(Ui.text(c, text.take(8000), 12f, Theme.text3).apply { setTextIsSelectable(true) })
        }
        if (vb.termsFiles.isEmpty()) box.addView(Ui.text(c, t("voice_terms_missing"), 12f, Theme.text3))
        if (vb.otherInfo.isNotBlank()) { box.addView(Ui.section(c, t("info"))); box.addView(Ui.text(c, vb.otherInfo.take(1500), 12f, Theme.text3)) }
        if (vb.errors.isNotEmpty()) { box.addView(Ui.section(c, t("errors"))); box.addView(Ui.text(c, vb.errors.take(30).joinToString("\n"), 12f, Theme.error)) }
        if (vb.warnings.isNotEmpty()) { box.addView(Ui.section(c, t("warnings"))); box.addView(Ui.text(c, vb.warnings.joinToString("\n"), 12f, Theme.warn)) }
        if (vb.unknownFiles.isNotEmpty()) { box.addView(Ui.section(c, t("unknown_files"))); box.addView(Ui.text(c, vb.unknownFiles.take(30).joinToString("\n"), 12f, Theme.text3)) }
        Ui.dialog(c).setTitle(vb.name).setView(Ui.scroll(c, box))
            .setPositiveButton(t("use_voice")) { _, _ ->
                act.ctl.setVoicebank(vb.id)
                if (pick) act.showEditor() else act.newProject()
            }
            .setNeutralButton(t("delete")) { _, _ ->
                Ui.confirm(c, t("delete"), t("delete_voice_q"), t("delete")) {
                    app.forgetVoicebank(vb.id)
                    File(app.libraryDir, vb.id).deleteRecursively()
                    refresh()
                }
            }
            .setNegativeButton(t("close"), null).show()
    }
}
