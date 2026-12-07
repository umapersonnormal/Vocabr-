package com.vokanta.core.voicebank

import com.vokanta.core.util.TextDecoding
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.nio.charset.Charset

/**
 * Loads classic UTAU voicebanks from a directory.
 * Port of OpenUtau.Classic.VoicebankLoader (MIT, Copyright (c) 2014 StAkira):
 * character.txt, character.yaml, prefix.map (+ prefix/<color>.map), recursive oto.ini sets,
 * "#Charset:" declarations, missing-wav detection, NFD file name matching, filename aliases.
 * Additions: UTF-8 auto-detection when no encoding is declared; voicebanks without character.txt
 * (oto.ini only) are accepted.
 */
object VoicebankLoader {
    const val CHAR_TXT = "character.txt"
    const val CHAR_YAML = "character.yaml"
    const val OTO_INI = "oto.ini"

    /** Returns directories under [root] that look like voicebank roots (contain character.txt, or oto.ini with no character.txt above). */
    fun findVoicebankRoots(root: File, maxDepth: Int = 4): List<File> {
        val result = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth || !dir.isDirectory) return
            val files = dir.listFiles() ?: return
            if (files.any { it.isFile && it.name.equals(CHAR_TXT, true) }) { result.add(dir); return }
            if (files.any { it.isFile && it.name.equals(OTO_INI, true) }) { result.add(dir); return }
            files.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return result
    }

    fun load(dir: File, id: String = dir.name, checkWav: Boolean = true): Voicebank {
        val vb = Voicebank(id, dir)
        val yamlFile = findFile(dir, CHAR_YAML)
        var yaml: Map<*, *>? = null
        if (yamlFile != null) {
            try {
                val text = TextDecoding.decode(yamlFile.readBytes(), TextDecoding.UTF8)
                yaml = Yaml(LoaderOptions()).load<Any?>(text.removePrefix("﻿")) as? Map<*, *>
            } catch (e: Exception) {
                vb.warnings.add("character.yaml inválido: ${e.message}")
            }
        }
        val declared = TextDecoding.charsetFor(yaml?.get("text_file_encoding") as? String)
        if (declared != null) vb.textFileEncoding = declared
        val charTxt = findFile(dir, CHAR_TXT)
        if (charTxt != null) {
            val bytes = charTxt.readBytes()
            if (declared == null) vb.textFileEncoding = TextDecoding.detect(bytes)
            parseCharacterTxt(vb, TextDecoding.decode(bytes, declared ?: vb.textFileEncoding))
        } else {
            vb.warnings.add("character.txt ausente; usando o nome da pasta.")
        }
        if (vb.name.isBlank()) vb.name = dir.name
        yaml?.let { applyConfig(vb, it) }
        if (vb.subbanks.isEmpty()) loadPrefixMap(vb)
        if (vb.subbanks.isEmpty()) vb.subbanks.add(Subbank())
        loadOtoSets(vb, dir, checkWav)
        vb.index()
        catalogUnknownFiles(vb)
        if (vb.otos.isEmpty()) vb.errors.add("Nenhum alias válido encontrado (oto.ini ausente ou vazio).")
        vb.language = guessLanguage(vb)
        vb.termsFiles = findTermsFiles(dir)
        return vb
    }

    private val TERMS_NAME = Regex("(?i)(read.?me|terms|licen[cs]e|rules|規約|許諾|利用|説明|はじめに|注意|使用|お読み)")

    /** The author's readme / terms of use (text files at the top of the voicebank folder). */
    fun findTermsFiles(dir: File): List<Pair<String, String>> =
        (dir.listFiles() ?: emptyArray()).filter {
            it.isFile && it.length() in 1..200_000 && it.extension.equals("txt", true) &&
                !it.name.equals(CHAR_TXT, true) && !it.name.equals("install.txt", true) && TERMS_NAME.containsMatchIn(it.name)
        }.sortedBy { it.name.lowercase() }.take(5).map { it.name to TextDecoding.decode(it.readBytes()).trim() }

    private fun findFile(dir: File, name: String): File? =
        dir.listFiles()?.firstOrNull { it.isFile && it.name.equals(name, ignoreCase = true) }

    fun parseCharacterTxt(vb: Voicebank, text: String) {
        val other = ArrayList<String>()
        for (raw in TextDecoding.lines(text)) {
            val line = raw.trim()
            var s = line.split("=", limit = 2)
            if (s.size < 2) s = line.split(":", limit = 2)
            if (s.size < 2) s = line.split("：", limit = 2)
            if (s.size == 2) {
                val k = s[0].trim().lowercase()
                val v = s[1].trim()
                when {
                    k == "name" -> vb.name = v
                    k == "名前" && vb.name.isEmpty() -> vb.name = v
                    k == "image" -> vb.image = v.replace('\\', '/')
                    k == "author" || k == "created by" -> vb.author = v
                    k.startsWith("voice") || k == "cv" -> vb.voice = v
                    k == "sample" -> vb.sample = v.replace('\\', '/')
                    k == "web" -> vb.web = v
                    k == "version" -> vb.version = v
                    else -> other.add(line)
                }
            } else if (line.isNotEmpty()) other.add(line)
        }
        vb.otherInfo = other.joinToString("\n")
    }

    private fun applyConfig(vb: Voicebank, y: Map<*, *>) {
        (y["name"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.name = it }
        (y["image"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.image = it.replace('\\', '/') }
        (y["portrait"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.portrait = it.replace('\\', '/') }
        (y["author"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.author = it }
        (y["voice"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.voice = it }
        (y["web"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.web = it }
        (y["version"]?.toString())?.takeIf { it.isNotBlank() }?.let { vb.version = it }
        (y["sample"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.sample = it }
        (y["default_phonemizer"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.defaultPhonemizer = it }
        (y["singer_type"] as? String)?.takeIf { it.isNotBlank() }?.let { vb.singerType = it }
        (y["use_filename_as_alias"] as? Boolean)?.let { vb.useFilenameAsAlias = it }
        (y["subbanks"] as? List<*>)?.forEach { item ->
            val m = item as? Map<*, *> ?: return@forEach
            val ranges = (m["tone_ranges"] as? List<*>)?.map { it.toString() } ?: emptyList()
            vb.subbanks.add(Subbank(m["color"]?.toString() ?: "", m["prefix"]?.toString() ?: "", m["suffix"]?.toString() ?: "", ranges))
        }
    }

    private fun loadPrefixMap(vb: Voicebank) {
        findFile(vb.dir, "prefix.map")?.let { loadMap(vb, it, "") }
        val mapDir = File(vb.dir, "prefix")
        if (mapDir.isDirectory) {
            mapDir.listFiles()?.filter { it.isFile && it.name.endsWith(".map", true) }?.sortedBy { it.name }?.forEach {
                loadMap(vb, it, it.name.substringBeforeLast('.'))
            }
        }
    }

    /** prefix.map lines: "<tone>\t<prefix>\t<suffix>". Consecutive tones are merged into ranges. */
    private fun loadMap(vb: Voicebank, file: File, color: String) {
        try {
            val text = TextDecoding.decode(file.readBytes(), vb.textFileEncoding)
            val map = LinkedHashMap<Pair<String, String>, java.util.TreeSet<Int>>()
            for (line in TextDecoding.lines(text)) {
                val s = line.split('\t')
                if (s.size == 3) {
                    val tone = com.vokanta.core.music.MusicMath.nameToTone(s[0])
                    if (tone < 0) continue
                    map.getOrPut(Pair(s[1], s[2])) { java.util.TreeSet() }.add(tone)
                }
            }
            for ((key, tones) in map) {
                if (key.first.isEmpty() && key.second.isEmpty() && color.isEmpty()) {
                    // still record it (OpenUtau does), harmless
                }
                val ranges = ArrayList<String>()
                var start = -1; var end = -1
                for (i in 0..com.vokanta.core.music.MusicMath.TONE_COUNT) {
                    if (tones.contains(i) && i < com.vokanta.core.music.MusicMath.TONE_COUNT) {
                        if (start < 0) start = i else end = i
                    } else if (start >= 0) {
                        val n = com.vokanta.core.music.MusicMath::toneName
                        ranges.add(if (end >= 0) "${n(start)}-${n(end)}" else n(start))
                        start = -1; end = -1
                    }
                }
                vb.subbanks.add(Subbank(color, key.first, color + key.second, ranges))
            }
        } catch (e: Exception) {
            vb.warnings.add("Falha ao ler ${file.name}: ${e.message}")
        }
    }

    private fun loadOtoSets(vb: Voicebank, dir: File, checkWav: Boolean) {
        val otoFile = findFile(dir, OTO_INI)
        if (otoFile != null) {
            val rel = dir.relativeTo(vb.dir).path.replace('\\', '/').let { if (it == ".") "" else it }
            val set = parseOtoSet(otoFile, rel, vb.textFileEncoding, checkWav, vb.useFilenameAsAlias)
            vb.otoSets.add(set)
        }
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach {
            loadOtoSets(vb, it, checkWav)
        }
    }

    fun parseOtoSet(file: File, setName: String, fallback: Charset, checkWav: Boolean = true, useFilenameAsAlias: Boolean? = null): OtoSet {
        val bytes = file.readBytes()
        val declared = declaredCharset(bytes)
        val enc = declared ?: if (TextDecoding.hasUtf8Bom(bytes)) TextDecoding.UTF8 else fallback
        val text = TextDecoding.decode(bytes, enc)
        val set = OtoSet(file.path, setName)
        val dir = file.parentFile
        TextDecoding.lines(text).forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            set.otos.add(parseOto(line, i, file.name, setName, dir))
        }
        val result = OtoSet(set.file, set.name)
        val otos = if (checkWav) checkWavExist(set.otos, dir) else set.otos
        result.otos.addAll(otos)
        addAliasForMissingFiles(result, dir)
        if (useFilenameAsAlias == true) addFilenameAlias(result)
        return result
    }

    private fun declaredCharset(bytes: ByteArray): Charset? {
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1)
        for (l in TextDecoding.lines(head).take(10)) {
            val t = l.trim().removePrefix("ï»¿")
            if (t.startsWith("#Charset:")) return TextDecoding.charsetFor(t.removePrefix("#Charset:"))
        }
        return null
    }

    fun parseOto(line: String, lineNo: Int, fileName: String, setName: String, dir: File?): Oto {
        val format = "<wav>=<alias>,<offset>,<consonant>,<cutoff>,<preutter>,<overlap>"
        val trace = "\"$fileName\" linha ${lineNo + 1}: \"$line\""
        val eq = line.indexOf('=')
        if (eq < 0) return Oto("", "", 0.0, 0.0, 0.0, 0.0, 0.0, false, "$trace\nFormato esperado $format.", setName, line = lineNo)
        val wav = line.substring(0, eq).trim()
        val parts = line.substring(eq + 1).split(',')
        var alias = parts.getOrNull(0) ?: ""
        if (alias.isEmpty()) alias = wav.substringBeforeLast('.')
        val nums = DoubleArray(5)
        val names = arrayOf("offset", "consonant", "cutoff", "preutter", "overlap")
        for (k in 0 until 5) {
            val s = parts.getOrNull(k + 1)?.trim()
            if (s.isNullOrEmpty()) { nums[k] = 0.0; continue }
            val v = s.toDoubleOrNull()
            if (v == null || v.isNaN() || v.isInfinite()) {
                return Oto(alias, wav, 0.0, 0.0, 0.0, 0.0, 0.0, false, "$trace\nFalha ao ler ${names[k]}.", setName,
                    file = dir?.let { File(it, wav).path } ?: "", line = lineNo)
            }
            nums[k] = v
        }
        return Oto(alias, wav, maxOf(0.0, nums[0]), maxOf(0.0, nums[1]), nums[2], maxOf(0.0, nums[3]), nums[4], true, "", setName,
            file = dir?.let { File(it, wav).path } ?: "", line = lineNo)
    }

    private fun checkWavExist(otos: List<Oto>, dir: File): List<Oto> {
        val existing = dir.listFiles()?.filter { it.isFile }?.map { it.name } ?: emptyList()
        val exact = existing.toHashSet()
        val nfc = existing.associateBy { TextDecoding.nfc(it) }
        val lower = existing.associateBy { TextDecoding.nfc(it).lowercase() }
        return otos.map { oto ->
            if (!oto.isValid) return@map oto
            if (exact.contains(oto.wav)) return@map oto
            val alt = nfc[TextDecoding.nfc(oto.wav)] ?: lower[TextDecoding.nfc(oto.wav).lowercase()]
            if (alt != null) oto.copy(wav = alt, file = File(dir, alt).path).also { it.phonetic = oto.phonetic }
            else oto.copy(isValid = false, error = "Arquivo de som ausente: ${File(dir, oto.wav).path} (alias \"${oto.alias}\")")
        }
    }

    private fun addAliasForMissingFiles(set: OtoSet, dir: File) {
        val known = set.otos.filter { it.isValid }.map { it.wav }.toHashSet()
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".wav", true) }?.sortedBy { it.name }?.forEach { f ->
            if (!known.contains(f.name)) {
                set.otos.add(Oto(f.name.substringBeforeLast('.'), f.name, 0.0, 0.0, 0.0, 0.0, 0.0, true, "", set.name, f.path))
            }
        }
    }

    private fun addFilenameAlias(set: OtoSet) {
        val files = set.otos.filter { it.isValid }.map { it.wav }.distinct()
        for (wav in files) {
            val name = wav.substringBeforeLast('.')
            if (set.otos.none { it.alias == name }) {
                val ref = set.otos.filter { it.wav == wav }.minByOrNull { it.offset } ?: continue
                set.otos.add(ref.copy(alias = name).also { it.phonetic = name })
            }
        }
    }

    /** Records files whose purpose is unknown to the loader (reported in the voicebank info screen). */
    private fun catalogUnknownFiles(vb: Voicebank) {
        val known = setOf("wav", "frq", "ini", "txt", "yaml", "yml", "map", "bmp", "png", "jpg", "jpeg", "gif",
            "llsm", "mrq", "dio", "star", "platinum", "pmk", "frc", "vs4ufrq", "zip", "md", "pdf", "ico", "uspec", "ust", "ustx")
        vb.dir.walkTopDown().maxDepth(6).filter { it.isFile }.forEach { f ->
            val ext = f.name.substringAfterLast('.', "").lowercase()
            if (ext !in known) vb.unknownFiles.add(f.relativeTo(vb.dir).path)
        }
    }

    private fun guessLanguage(vb: Voicebank): String? {
        var kana = 0; var latin = 0
        for (oto in vb.otos) {
            val a = oto.phonetic
            if (a.any { it in '぀'..'ヿ' }) kana++ else if (a.any { it in 'a'..'z' }) latin++
        }
        return when {
            kana == 0 && latin == 0 -> null
            kana >= latin -> "ja"
            else -> "en"
        }
    }
}
