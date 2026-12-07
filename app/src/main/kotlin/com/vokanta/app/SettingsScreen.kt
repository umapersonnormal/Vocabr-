package com.vokanta.app

import com.vokanta.app.ui.Icon
import com.vokanta.app.ui.Theme
import com.vokanta.app.ui.Ui

class SettingsScreen(val act: MainActivity) {
    private val c = act
    private val app = act.app
    val root = Ui.vertical(c) {
        setBackgroundColor(Theme.bg)
        addView(Ui.horizontal(c, Ui.dp(c, 6f)) {
            setBackgroundColor(Theme.panel)
            addView(Ui.iconButton(c, Icon.BACK, t("close")) { act.handleBack() })
            addView(Ui.title(c, t("settings")), Ui.lp(0, Ui.WRAP, 1f))
        })
        addView(Ui.scroll(c, Ui.vertical(c, Ui.dp(c, 16f)) {
            addView(Ui.section(c, t("app_language")))
            val langs = listOf("system" to t("system_default")) + I18n.LANGS
            val cur = app.prefs.getString("lang", "system")
            addView(Ui.button(c, langs.firstOrNull { it.first == cur }?.second ?: t("system_default")) {
                Ui.choose(c, t("app_language"), langs.map { it.second }, langs.indexOfFirst { it.first == cur }) { i ->
                    app.prefs.edit().putString("lang", langs[i].first).apply(); I18n.setLanguage(langs[i].first); act.openSettings()
                }
            }, Ui.lp())
            addView(Ui.section(c, t("storage")))
            val opts = app.storageOptions()
            addView(Ui.button(c, opts.firstOrNull { it.second.path == app.libraryDir.path }?.first ?: app.libraryDir.path) {
                Ui.choose(c, t("storage"), opts.map { it.first + "\n" + it.second.path }, opts.indexOfFirst { it.second.path == app.libraryDir.path }) { i ->
                    app.setLibraryDir(opts[i].second); act.openSettings()
                }
            }, Ui.lp())
            addView(Ui.text(c, app.libraryDir.path, 11f, Theme.text3))
            addView(Ui.section(c, t("export_format")))
            val rates = listOf(44100, 48000); val bits = listOf(16, 24)
            addView(Ui.button(c, "${t("sample_rate")}: ${app.exportSampleRate} Hz") {
                Ui.choose(c, t("sample_rate"), rates.map { "$it Hz" }, rates.indexOf(app.exportSampleRate)) { i -> app.exportSampleRate = rates[i]; act.openSettings() }
            }, Ui.lp())
            addView(Ui.button(c, "${t("bit_depth")}: ${app.exportBits} bit") {
                Ui.choose(c, t("bit_depth"), bits.map { "$it bit PCM" }, bits.indexOf(app.exportBits)) { i -> app.exportBits = bits[i]; act.openSettings() }
            }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.section(c, t("resampler")))
            addView(Ui.text(c, t("resampler_desc"), 13f, Theme.text2))
            addView(Ui.switch(c, t("phase_comp"), app.prefs.getBoolean("phaseComp", true)) { app.setPhaseComp(it) })
            addView(Ui.switch(c, t("auto_render"), app.autoRender) { app.autoRender = it })
            addView(Ui.switch(c, t("note_preview"), app.notePreview) { app.notePreview = it })
            addView(Ui.button(c, "${t("default_lyric")}: ${app.defaultLyric}") {
                Ui.prompt(c, t("default_lyric"), app.defaultLyric) { s -> if (s.isNotBlank()) app.defaultLyric = s.trim(); act.openSettings() }
            }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.button(c, t("clear_cache")) { app.engine.clearCaches(); app.sampleBank.clear(); com.vokanta.core.render.AudioTracks.clearCache(); Ui.toast(c, t("cache_cleared")) }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.section(c, t("about")))
            addView(Ui.text(c, t("about_text"), 12f, Theme.text3))
            addView(Ui.button(c, t("licenses_credits")) { act.openLicenses() }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
        }), Ui.lp(Ui.MATCH, 0, 1f))
    }

    companion object {
        const val ABOUT = "Vokanta 0.9.1 — sintetizador vocal compatível com voicebanks UTAU, para Android.\n\n" +
            "Contém código portado e dados do OpenUtau (https://github.com/stakira/OpenUtau), licença MIT, " +
            "Copyright (c) 2014 StAkira; dicionário CMUdict, Copyright (C) 1993-2015 Carnegie Mellon University (licença BSD); " +
            "bibliotecas Kotlin (JetBrains) e SnakeYAML, licença Apache 2.0. Os textos completos das licenças estão em \"Licenças e créditos\".\n\n" +
            "O Vokanta é um projeto independente: não é afiliado, patrocinado nem endossado pelos autores do UTAU ou do OpenUtau, " +
            "pela Yamaha (VOCALOID) nem por autores de voicebanks. Nenhum voicebank acompanha o app. " +
            "Os voicebanks pertencem aos seus autores: use cada um apenas como os termos do autor permitem."
        const val ABOUT_EN = "Vokanta 0.9.1 — vocal synthesizer compatible with UTAU voicebanks, for Android.\n\n" +
            "Contains code and data ported from OpenUtau (https://github.com/stakira/OpenUtau), MIT License, " +
            "Copyright (c) 2014 StAkira; the CMUdict dictionary, Copyright (C) 1993-2015 Carnegie Mellon University (BSD license); " +
            "Kotlin (JetBrains) and SnakeYAML libraries, Apache License 2.0. The full license texts are under \"Licenses and credits\".\n\n" +
            "Vokanta is an independent project: it is not affiliated with, sponsored or endorsed by the authors of UTAU or OpenUtau, " +
            "Yamaha (VOCALOID) or any voicebank author. No voicebank is included with the app. " +
            "Voicebanks belong to their authors: use each one only as its author's terms allow."
    }
}
