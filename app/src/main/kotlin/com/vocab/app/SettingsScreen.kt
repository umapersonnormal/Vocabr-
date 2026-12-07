package com.vocab.app

import com.vocab.app.ui.Icon
import com.vocab.app.ui.Theme
import com.vocab.app.ui.Ui

class SettingsScreen(val act: MainActivity) {
    private val c = act
    private val app = act.app
    val root = Ui.vertical(c) {
        setBackgroundColor(Theme.bg)
        addView(Ui.horizontal(c, Ui.dp(c, 6f)) {
            setBackgroundColor(Theme.panel)
            addView(Ui.iconButton(c, Icon.BACK, t("close")) { @Suppress("DEPRECATION") act.onBackPressed() })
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
            addView(Ui.button(c, t("clear_cache")) { app.engine.clearCaches(); app.sampleBank.clear(); com.vocab.core.render.AudioTracks.clearCache(); Ui.toast(c, t("cache_cleared")) }, Ui.lp().apply { topMargin = Ui.dp(c, 8f) })
            addView(Ui.section(c, t("about")))
            addView(Ui.text(c, t("about_text"), 12f, Theme.text3))
        }), Ui.lp(Ui.MATCH, 0, 1f))
    }

    companion object {
        const val ABOUT = "Vocab 0.7.0 — sintetizador vocal UTAU para Android.\n\n" +
            "Contém código portado do OpenUtau (https://github.com/openutau/OpenUtau), licença MIT, Copyright (c) 2014 StAkira e colaboradores: " +
            "leitura de voicebanks (oto.ini, character.txt/yaml, prefix.map), phonemizers JA VCV, JA CVVC e EN Arpasing, cálculo de preutterance/overlap/envelope, " +
            "parâmetros de renderização (ResamplerItem) e wavtool (SharpWavtool). Dicionário CMUdict (Carnegie Mellon University, licença BSD).\n\n" +
            "Os voicebanks pertencem aos seus autores; respeite os termos de uso de cada banco."
        const val ABOUT_EN = "Vocab 0.7.0 — UTAU vocal synthesizer for Android.\n\n" +
            "Contains code ported from OpenUtau (https://github.com/openutau/OpenUtau), MIT license, Copyright (c) 2014 StAkira and contributors: " +
            "voicebank loading (oto.ini, character.txt/yaml, prefix.map), JA VCV, JA CVVC, EN Arpasing and EN ARPA+ phonemizers, preutterance/overlap/envelope " +
            "computation, render parameters (ResamplerItem) and wavtool (SharpWavtool). CMUdict dictionary (Carnegie Mellon University, BSD license).\n\n" +
            "Voicebanks belong to their authors; respect each bank's terms of use."
    }
}
