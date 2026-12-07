package com.vokanta.core.voicebank

import com.vokanta.core.util.TextDecoding
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * Installs voicebanks into a library directory. Supports ZIP archives (with Shift_JIS names,
 * install.txt "folder="/"contentsdir=" as in UTAU) and plain folders. Original files are never modified:
 * the bank is extracted / copied into the library.
 */
class VoicebankInstaller(private val libraryDir: File) {
    interface Progress {
        fun onProgress(done: Long, total: Long, current: String)
        fun isCancelled(): Boolean = false
    }

    class InstallResult(val installedDirs: List<File>, val warnings: List<String>)

    class CancelledException : IOException("Importação cancelada.")

    fun installZip(zip: File, progress: Progress? = null): InstallResult {
        libraryDir.mkdirs()
        val warnings = ArrayList<String>()
        ZipArchive(zip).use { archive ->
            val entries = archive.entries.filter { !it.isDirectory && !it.name.startsWith("__MACOSX/") && !it.name.substringAfterLast('/').startsWith("._") }
            if (entries.isEmpty()) throw IOException("O arquivo ZIP está vazio.")
            // install.txt
            var contentsDir: String? = null
            var folder: String? = null
            archive.entries.firstOrNull { it.name.equals("install.txt", true) }?.let { e ->
                val text = TextDecoding.decode(archive.open(e).use { it.readBytes() })
                for (l in TextDecoding.lines(text)) {
                    val kv = l.split('=', limit = 2)
                    if (kv.size == 2) when (kv[0].trim().lowercase()) {
                        "contentsdir" -> contentsDir = kv[1].trim().trim('/', '\\')
                        "folder" -> folder = kv[1].trim().trim('/', '\\')
                    }
                }
            }
            val prefix = contentsDir?.takeIf { it.isNotEmpty() }?.let { "$it/" }
            val selected = if (prefix != null && entries.any { it.name.startsWith(prefix) }) entries.filter { it.name.startsWith(prefix) } else entries
            val baseName = sanitize(folder ?: contentsDir ?: zip.name.substringBeforeLast('.'))
            val target = uniqueDir(baseName)
            val tmp = File(libraryDir, ".installing-" + System.nanoTime())
            tmp.mkdirs()
            try {
                val total = selected.sumOf { it.size }
                var done = 0L
                val buf = ByteArray(1 shl 16)
                for (e in selected) {
                    if (progress?.isCancelled() == true) throw CancelledException()
                    val rel = if (prefix != null && e.name.startsWith(prefix)) e.name.substring(prefix.length) else e.name
                    if (rel.isEmpty() || rel.equals("install.txt", true)) continue
                    val out = File(tmp, rel)
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                        warnings.add("Entrada ignorada (caminho inseguro): ${e.name}"); continue
                    }
                    out.parentFile?.mkdirs()
                    val crc = CRC32()
                    try {
                        archive.open(e).use { input ->
                            out.outputStream().buffered(1 shl 16).use { os ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    os.write(buf, 0, n); crc.update(buf, 0, n)
                                    done += n
                                }
                            }
                        }
                        if (crc.value != e.crc) warnings.add("CRC incorreto (arquivo possivelmente corrompido): ${e.name}")
                    } catch (ex: IOException) {
                        if (ex is CancelledException) throw ex
                        warnings.add("Falha ao extrair ${e.name}: ${ex.message}")
                    }
                    progress?.onProgress(done, total, rel)
                }
                // If everything sits inside a single top folder, use it as root.
                var root = tmp
                while (true) {
                    val children = root.listFiles() ?: break
                    if (children.size == 1 && children[0].isDirectory) root = children[0] else break
                }
                if (VoicebankLoader.findVoicebankRoots(root).isEmpty())
                    throw IOException("Nenhum voicebank UTAU encontrado no ZIP (faltam character.txt / oto.ini).")
                if (!root.renameTo(target)) {
                    root.copyRecursively(target, overwrite = true)
                }
                return InstallResult(listOf(target), warnings)
            } finally {
                tmp.deleteRecursively()
            }
        }
    }

    /** Copies a voicebank folder into the library (the source is left untouched). */
    fun installFolder(source: File, progress: Progress? = null): InstallResult {
        if (VoicebankLoader.findVoicebankRoots(source).isEmpty()) throw IOException("A pasta não contém um voicebank UTAU (character.txt / oto.ini).")
        val target = uniqueDir(sanitize(source.name))
        val files = source.walkTopDown().filter { it.isFile }.toList()
        val total = files.sumOf { it.length() }
        var done = 0L
        for (f in files) {
            if (progress?.isCancelled() == true) { target.deleteRecursively(); throw CancelledException() }
            val out = File(target, f.relativeTo(source).path)
            out.parentFile?.mkdirs()
            f.copyTo(out, overwrite = true)
            done += f.length()
            progress?.onProgress(done, total, f.name)
        }
        return InstallResult(listOf(target), emptyList())
    }

    private fun sanitize(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "voicebank" }

    private fun uniqueDir(base: String): File {
        var f = File(libraryDir, base)
        var i = 2
        while (f.exists()) { f = File(libraryDir, "$base ($i)"); i++ }
        return f
    }
}
