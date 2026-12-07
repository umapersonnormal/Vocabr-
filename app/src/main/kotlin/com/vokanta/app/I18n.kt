package com.vokanta.app

import java.util.Locale

/**
 * String table. Column 0 = Português (Brasil) (default), column 1 = English (fallback for every language).
 * The other languages live in resources/com/vokanta/app/i18n/<code>.txt ("key=value" per line, UTF-8);
 * a missing key falls back to English. To add a language, add a file and an entry in [LANGS].
 */
object I18n {
    val LANGS = listOf(
        "pt-BR" to "Português (Brasil)", "en" to "English", "ja" to "日本語", "zh-CN" to "简体中文", "ko" to "한국어",
        "es" to "Español", "zh-TW" to "繁體中文", "ru" to "Русский", "fr" to "Français", "de" to "Deutsch",
        "id" to "Bahasa Indonesia", "it" to "Italiano", "pl" to "Polski", "th" to "ไทย",
    )
    @Volatile var lang: Int = 0
    @Volatile private var extra: Map<String, String>? = null
    @Volatile var code: String = "pt-BR"
        private set

    /** Maps the device locale to one of [LANGS]. */
    fun systemCode(locale: Locale = Locale.getDefault()): String {
        val l = locale.language
        return when {
            l == "pt" -> "pt-BR"
            l == "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            l == "in" || l == "id" -> "id"
            LANGS.any { it.first == l } -> l
            else -> "en"
        }
    }

    fun setLanguage(c: String?) {
        val target = if (c == null || c == "system") systemCode() else c
        when {
            target.startsWith("pt") -> { lang = 0; extra = null; code = "pt-BR" }
            target == "en" || load(target) == null -> { lang = 1; extra = null; code = "en" }
            else -> { lang = 1; extra = load(target); code = target }
        }
    }

    fun load(c: String): Map<String, String>? {
        val stream = I18n::class.java.getResourceAsStream("/com/vokanta/app/i18n/$c.txt") ?: return null
        val m = HashMap<String, String>()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val i = line.indexOf('=')
                if (i > 0) m[line.substring(0, i).trim()] = line.substring(i + 1)
            }
        }
        return m
    }

    /** Keys of the built-in table (used by the translation checks). */
    val keys: Set<String> get() = table.keys
    /** Long license text: Portuguese and English only, other languages show the English text. */
    val englishOnlyKeys = setOf("about_text")

    private val table: Map<String, Array<String>> = mapOf(
        "app_name" to arrayOf("Vokanta", "Vokanta"),
        "tagline" to arrayOf("Sintetizador vocal compatível com voicebanks UTAU", "Vocal synthesizer compatible with UTAU voicebanks"),
        "new_project" to arrayOf("Novo projeto", "New project"),
        "open_project" to arrayOf("Abrir projeto", "Open project"),
        "open_project_desc" to arrayOf("Projetos, UST, USTX, VSQX, MIDI ou WAV", "Projects, UST, USTX, VSQX, MIDI or WAV"),
        "new_project_desc" to arrayOf("Comece a compor no piano roll", "Start composing in the piano roll"),
        "import_voicebank" to arrayOf("Importar voicebank", "Import voicebank"),
        "import_voicebank_desc" to arrayOf("Arquivo ZIP ou pasta UTAU", "UTAU ZIP file or folder"),
        "library" to arrayOf("Biblioteca de vozes", "Voice library"),
        "library_desc" to arrayOf("Bancos instalados", "Installed voicebanks"),
        "recent" to arrayOf("Recentes", "Recent"),
        "recover_title" to arrayOf("Recuperar projeto", "Recover project"),
        "recover_msg" to arrayOf("O aplicativo foi fechado inesperadamente. Deseja recuperar o último salvamento automático?", "The app closed unexpectedly. Recover the last autosave?"),
        "recover" to arrayOf("Recuperar", "Recover"),
        "discard" to arrayOf("Descartar", "Discard"),
        "save" to arrayOf("Salvar", "Save"),
        "save_as" to arrayOf("Salvar como…", "Save as…"),
        "saved" to arrayOf("Projeto salvo", "Project saved"),
        "open" to arrayOf("Abrir", "Open"),
        "open_file" to arrayOf("Abrir arquivo…", "Open file…"),
        "undo" to arrayOf("Desfazer", "Undo"),
        "redo" to arrayOf("Refazer", "Redo"),
        "settings" to arrayOf("Configurações", "Settings"),
        "export_wav" to arrayOf("Exportar WAV", "Export WAV"),
        "export_project" to arrayOf("Exportar projeto…", "Export project…"),
        "import_midi_ust" to arrayOf("Importar MIDI / UST / USTX / VSQX / WAV", "Import MIDI / UST / USTX / VSQX / WAV"),
        "tempo_meter" to arrayOf("Andamento e compasso", "Tempo and time signature"),
        "bpm" to arrayOf("BPM", "BPM"),
        "beats_per_bar" to arrayOf("Tempos por compasso", "Beats per bar"),
        "beat_unit" to arrayOf("Unidade de tempo", "Beat unit"),
        "cancel" to arrayOf("Cancelar", "Cancel"),
        "ok" to arrayOf("OK", "OK"),
        "close" to arrayOf("Fechar", "Close"),
        "delete" to arrayOf("Excluir", "Delete"),
        "rename" to arrayOf("Renomear", "Rename"),
        "project_name" to arrayOf("Nome do projeto", "Project name"),
        "lyric" to arrayOf("Letra", "Lyric"),
        "edit_lyric" to arrayOf("Editar letra", "Edit lyric"),
        "lyrics_hint" to arrayOf("Separe sílabas por espaço para preencher várias notas", "Separate syllables with spaces to fill several notes"),
        "phonetic_hint" to arrayOf("Dica fonética", "Phonetic hint"),
        "voice" to arrayOf("Voz", "Voice"),
        "no_voice" to arrayOf("Nenhuma voz selecionada", "No voice selected"),
        "choose_voice" to arrayOf("Escolher voz", "Choose voice"),
        "change_voice" to arrayOf("Trocar voz", "Change voice"),
        "language" to arrayOf("Idioma", "Language"),
        "phonemizer" to arrayOf("Phonemizer", "Phonemizer"),
        "recommended" to arrayOf("recomendado", "recommended"),
        "detected" to arrayOf("Detectado", "Detected"),
        "rendering" to arrayOf("Renderizando…", "Rendering…"),
        "ready" to arrayOf("Pronto", "Ready"),
        "render_error" to arrayOf("Erro na renderização", "Render error"),
        "missing_samples" to arrayOf("samples ausentes", "missing samples"),
        "volume" to arrayOf("Volume", "Volume"),
        "velocity" to arrayOf("Velocity (consoante)", "Velocity (consonant)"),
        "modulation" to arrayOf("Modulação", "Modulation"),
        "gender" to arrayOf("Gênero (formantes)", "Gender (formants)"),
        "breathiness" to arrayOf("Respiração", "Breathiness"),
        "attack" to arrayOf("Ataque", "Attack"),
        "decay" to arrayOf("Decaimento", "Decay"),
        "vibrato" to arrayOf("Vibrato", "Vibrato"),
        "vib_start" to arrayOf("Posição inicial (% da nota)", "Start position (% of note)"),
        "vib_depth" to arrayOf("Profundidade (cents)", "Depth (cents)"),
        "vib_period" to arrayOf("Velocidade (ms por ciclo)", "Speed (ms per cycle)"),
        "vib_in" to arrayOf("Entrada gradual (%)", "Fade in (%)"),
        "vib_out" to arrayOf("Saída gradual (%)", "Fade out (%)"),
        "vib_shift" to arrayOf("Fase (%)", "Phase (%)"),
        "vib_intensity" to arrayOf("Intensidade (volume, %)", "Intensity (volume link, %)"),
        "pitch" to arrayOf("Pitch", "Pitch"),
        "auto_portamento" to arrayOf("Portamento automático", "Automatic portamento"),
        "reset_pitch" to arrayOf("Limpar curva de pitch", "Reset pitch curve"),
        "note" to arrayOf("Nota", "Note"),
        "expression" to arrayOf("Expressão", "Expression"),
        "phonemes" to arrayOf("Fonemas", "Phonemes"),
        "phoneme_editor" to arrayOf("Editor de fonemas", "Phoneme editor"),
        "alias" to arrayOf("Alias", "Alias"),
        "offset_ticks" to arrayOf("Deslocamento (ticks)", "Offset (ticks)"),
        "preutter_delta" to arrayOf("Δ Preutterance (ms)", "Δ Preutterance (ms)"),
        "overlap_delta" to arrayOf("Δ Overlap (ms)", "Δ Overlap (ms)"),
        "reset" to arrayOf("Restaurar", "Reset"),
        "recalculate" to arrayOf("Recalcular", "Recalculate"),
        "play_note" to arrayOf("Tocar nota", "Play note"),
        "play_selection" to arrayOf("Tocar seleção", "Play selection"),
        "missing" to arrayOf("ausente", "missing"),
        "properties" to arrayOf("Propriedades", "Properties"),
        "select_note_hint" to arrayOf("Selecione uma nota para editar suas propriedades.", "Select a note to edit its properties."),
        "tool_pen" to arrayOf("Lápis", "Pen"),
        "tool_select" to arrayOf("Selecionar", "Select"),
        "tool_pan" to arrayOf("Mover", "Pan"),
        "quantize" to arrayOf("Quantização", "Quantize"),
        "quantize_off" to arrayOf("Livre", "Off"),
        "copy" to arrayOf("Copiar", "Copy"),
        "paste" to arrayOf("Colar", "Paste"),
        "select_all" to arrayOf("Selecionar tudo", "Select all"),
        "fit" to arrayOf("Ajustar à tela", "Zoom to fit"),
        "curves" to arrayOf("Curvas", "Curves"),
        "lane_pitd" to arrayOf("Pitch", "Pitch"),
        "lane_dyn" to arrayOf("Dinâmica", "Dynamics"),
        "lane_vel" to arrayOf("Velocity", "Velocity"),
        "lane_vol" to arrayOf("Volume", "Volume"),
        "lane_mod" to arrayOf("Modulação", "Modulation"),
        "importing" to arrayOf("Importando…", "Importing…"),
        "import_done" to arrayOf("Voicebank importado", "Voicebank imported"),
        "import_failed" to arrayOf("Falha na importação", "Import failed"),
        "import_zip" to arrayOf("Importar ZIP", "Import ZIP"),
        "import_folder" to arrayOf("Importar pasta", "Import folder"),
        "library_empty" to arrayOf("Nenhum voicebank instalado. Importe um arquivo ZIP ou uma pasta UTAU.", "No voicebanks installed. Import a UTAU ZIP file or folder."),
        "aliases" to arrayOf("aliases", "aliases"),
        "samples" to arrayOf("samples", "samples"),
        "subbanks" to arrayOf("Subbanks / faixas de pitch", "Subbanks / pitch ranges"),
        "oto_sets" to arrayOf("Conjuntos (pastas com oto.ini)", "Sets (folders with oto.ini)"),
        "author" to arrayOf("Autor", "Author"),
        "info" to arrayOf("Informações", "Information"),
        "errors" to arrayOf("Erros", "Errors"),
        "warnings" to arrayOf("Avisos", "Warnings"),
        "unknown_files" to arrayOf("Arquivos não reconhecidos", "Unrecognized files"),
        "phonetic_system" to arrayOf("Sistema fonético", "Phonetic system"),
        "use_voice" to arrayOf("Usar esta voz", "Use this voice"),
        "delete_voice_q" to arrayOf("Excluir este voicebank da biblioteca? (O arquivo original não é afetado.)", "Delete this voicebank from the library? (The original file is not affected.)"),
        "storage" to arrayOf("Armazenamento dos voicebanks", "Voicebank storage"),
        "storage_internal" to arrayOf("Memória interna do app", "App internal storage"),
        "storage_external" to arrayOf("Armazenamento do app (compartilhado)", "App storage (shared)"),
        "storage_sd" to arrayOf("Cartão SD", "SD card"),
        "export_format" to arrayOf("Formato de exportação", "Export format"),
        "sample_rate" to arrayOf("Taxa de amostragem", "Sample rate"),
        "bit_depth" to arrayOf("Profundidade de bits", "Bit depth"),
        "phase_comp" to arrayOf("Alinhamento de fase entre notas (convergence)", "Phase alignment between notes (convergence)"),
        "auto_render" to arrayOf("Renderizar automaticamente após edições", "Render automatically after edits"),
        "note_preview" to arrayOf("Pré-escuta ao criar/mover notas", "Preview when creating/moving notes"),
        "clear_cache" to arrayOf("Limpar cache de áudio", "Clear audio cache"),
        "cache_cleared" to arrayOf("Cache limpo", "Cache cleared"),
        "voice_terms" to arrayOf("Termos de uso do autor", "Author's terms of use"),
        "voice_terms_notice" to arrayOf("Este voicebank pertence ao autor dele, não ao Vokanta. Leia os termos abaixo e use-o somente como eles permitem (muitos proíbem uso comercial e redistribuição).", "This voicebank belongs to its author, not to Vokanta. Read the terms below and use it only as they allow (many forbid commercial use and redistribution)."),
        "voice_terms_missing" to arrayOf("Nenhum arquivo de termos (readme) foi encontrado neste voicebank. Consulte o site do autor antes de usá-lo.", "No terms (readme) file was found in this voicebank. Check the author's website before using it."),
        "licenses_credits" to arrayOf("Licenças e créditos", "Licenses and credits"),
        "about" to arrayOf("Sobre e licenças", "About and licenses"),
        "exported" to arrayOf("WAV exportado", "WAV exported"),
        "export_failed" to arrayOf("Falha ao exportar", "Export failed"),
        "nothing_to_render" to arrayOf("Não há notas para renderizar.", "There are no notes to render."),
        "open_failed" to arrayOf("Não foi possível abrir o arquivo", "Could not open the file"),
        "unsaved_changes" to arrayOf("Há alterações não salvas. Salvar antes de continuar?", "There are unsaved changes. Save before continuing?"),
        "dont_save" to arrayOf("Não salvar", "Don't save"),
        "projects" to arrayOf("Projetos", "Projects"),
        "no_projects" to arrayOf("Nenhum projeto salvo ainda.", "No saved projects yet."),
        "first_steps" to arrayOf("Primeiros passos: 1) importe um voicebank UTAU (ZIP), 2) crie um projeto, 3) toque no piano roll para criar notas e toque duas vezes para editar a letra.", "First steps: 1) import a UTAU voicebank (ZIP), 2) create a project, 3) tap the piano roll to create notes and double-tap to edit the lyric."),
        "need_voice" to arrayOf("Importe ou escolha um voicebank para ouvir a voz.", "Import or choose a voicebank to hear the voice."),
        "loading_voice" to arrayOf("Carregando voz…", "Loading voice…"),
        "selected_n" to arrayOf("%d notas selecionadas", "%d notes selected"),
        "duration" to arrayOf("Duração", "Duration"),
        "tone" to arrayOf("Altura", "Pitch (key)"),
        "app_language" to arrayOf("Idioma do aplicativo", "App language"),
        "system_default" to arrayOf("Padrão do sistema", "System default"),
        "suggestions" to arrayOf("Sugestões do voicebank", "Voicebank suggestions"),
        "resampler" to arrayOf("Resampler", "Resampler"),
        "add_track" to arrayOf("Adicionar faixa", "Add track"),
        "tracks" to arrayOf("Faixas", "Tracks"),
        "n_tracks" to arrayOf("%d faixas", "%d tracks"),
        "mute" to arrayOf("Mudo", "Mute"),
        "solo" to arrayOf("Solo", "Solo"),
        "track_menu" to arrayOf("Opções da faixa", "Track options"),
        "move_up" to arrayOf("Mover para cima", "Move up"),
        "move_down" to arrayOf("Mover para baixo", "Move down"),
        "duplicate_track" to arrayOf("Duplicar faixa", "Duplicate track"),
        "delete_track" to arrayOf("Excluir faixa", "Delete track"),
        "last_track" to arrayOf("O projeto precisa de pelo menos uma faixa.", "The project needs at least one track."),
        "no_voice_short" to arrayOf("sem voz", "no voice"),
        "audio_track" to arrayOf("Áudio (WAV)", "Audio (WAV)"),
        "tool_pitch_points" to arrayOf("Pontos de pitch (toque duas vezes para criar, arraste para mover)", "Pitch points (double-tap to add, drag to move)"),
        "tool_pitch_draw" to arrayOf("Desenhar pitch à mão", "Draw pitch by hand"),
        "delete_point" to arrayOf("Excluir ponto", "Delete point"),
        "resampler_desc" to arrayOf("PSOLA (integrado) · Wavtool: OpenUtau SharpWavtool (port)", "PSOLA (built-in) · Wavtool: OpenUtau SharpWavtool (port)"),
        "about_text" to arrayOf(SettingsScreen.ABOUT, SettingsScreen.ABOUT_EN),
        "track_name" to arrayOf("Faixa %d", "Track %d"),
        "default_lyric" to arrayOf("Letra padrão para novas notas", "Default lyric for new notes"),
    )

    fun t(key: String): String {
        extra?.get(key)?.let { return it }
        val row = table[key] ?: return key
        return row.getOrNull(lang) ?: row[0]
    }

    fun f(key: String, vararg args: Any?): String = String.format(t(key), *args)
}

fun t(key: String) = I18n.t(key)
