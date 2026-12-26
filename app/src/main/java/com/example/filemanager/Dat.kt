package com.example.filemanager

import android.util.Xml
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipFile

// ------------------------------------------------------------------ checksums

internal class FileHashes(
    val name: String,
    val size: Long,
    val crc32: String,
    val md5: String,
    val sha1: String,
    val sha256: String
)

internal object Hashing {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /** CRC32, MD5, SHA-1 e SHA-256 numa leitura só. [onBytes] recebe quantos bytes acabaram de ser lidos. */
    fun compute(file: File, onBytes: (Int) -> Unit): FileHashes {
        val crc = CRC32()
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha256 = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
                md5.update(buf, 0, n)
                sha1.update(buf, 0, n)
                sha256.update(buf, 0, n)
                onBytes(n)
            }
        }
        return FileHashes(
            file.name, file.length(), "%08x".format(crc.value),
            hex(md5.digest()), hex(sha1.digest()), hex(sha256.digest())
        )
    }

    fun crc32(file: File, onBytes: (Int) -> Unit): String {
        val crc = CRC32()
        FileInputStream(file).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
                onBytes(n)
            }
        }
        return "%08x".format(crc.value)
    }
}

// ------------------------------------------------------------------ DAT (Logiqx: No-Intro, Redump, MAME)

internal class DatGame(val name: String) {
    val roms = ArrayList<DatRom>()
}

internal class DatRom(val game: DatGame, val name: String, val size: Long, val crc: String)

internal class DatFile(val title: String, val games: List<DatGame>) {
    /** "crc:tamanho" -> ROMs com esse conteúdo (a mesma ROM pode estar em vários jogos). */
    val index: Map<String, List<DatRom>> by lazy {
        val map = HashMap<String, MutableList<DatRom>>()
        for (g in games) for (r in g.roms) map.getOrPut("${r.crc}:${r.size}") { ArrayList() }.add(r)
        map
    }
}

internal object DatParser {
    fun parse(file: File): DatFile {
        val parser = Xml.newPullParser()
        var title = file.nameWithoutExtension
        val games = ArrayList<DatGame>()
        FileInputStream(file).buffered(1 shl 16).use { input ->
            parser.setInput(input, null)
            var current: DatGame? = null
            var inHeader = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "header" -> inHeader = true
                        "name" -> if (inHeader) title = parser.nextText().trim().ifEmpty { title }
                        "game", "machine" -> {
                            val g = DatGame(parser.getAttributeValue(null, "name") ?: "?")
                            games.add(g)
                            current = g
                        }
                        "rom" -> {
                            val g = current
                            val crc = parser.getAttributeValue(null, "crc")?.trim()?.lowercase().orEmpty()
                            if (g != null && crc.isNotEmpty()) {
                                val size = parser.getAttributeValue(null, "size")?.trim()?.toLongOrNull() ?: 0L
                                g.roms.add(DatRom(g, parser.getAttributeValue(null, "name") ?: "?", size, crc.padStart(8, '0')))
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    when (parser.name) {
                        "header" -> inHeader = false
                        "game", "machine" -> current = null
                    }
                }
                event = parser.next()
            }
        }
        if (games.isEmpty()) error("Este arquivo não parece um DAT (nenhum jogo encontrado)")
        return DatFile(title, games)
    }
}

internal class DatReport(
    val title: String,
    val gameCount: Int,
    val ok: List<File>,
    val rename: List<Pair<File, String>>,
    val unknown: List<File>,
    val completeGames: Int,
    val missingGames: List<String>
)

internal object DatVerifier {
    private val IGNORED = setOf(
        "dat", "xml", "txt", "nfo", "jpg", "jpeg", "png", "gif", "m3u", "sfv", "md5", "sha1",
        "log", "db", "ini", "cfg", "pdf", "url"
    )

    private class Entry(val crc: String, val size: Long)

    private fun zipEntries(file: File): List<Entry> =
        ZipFile(file).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory }
                .map { Entry("%08x".format(it.crc and 0xFFFFFFFFL), it.size) }.toList()
        }

    @Suppress("DEPRECATION")
    private fun sevenZEntries(file: File): List<Entry> =
        SevenZFile(file).use { sz ->
            sz.entries.filter { !it.isDirectory && it.hasStream() }
                .map { Entry("%08x".format(it.crcValue and 0xFFFFFFFFL), it.size) }
        }

    /**
     * Confere os arquivos da pasta com o DAT: pelo conteúdo (CRC32 e tamanho), não pelo nome.
     * ZIP e 7z são lidos pelo índice, sem descompactar. [progress] recebe (nome, feito, total);
     * [check] deve lançar uma exceção se o usuário cancelou.
     */
    fun verify(
        dat: DatFile,
        folder: File,
        recursive: Boolean,
        progress: (String, Long, Long) -> Unit,
        check: () -> Unit
    ): DatReport {
        val files = DiscTools.walk(listOf(folder), recursive)
            .filter { it.extension.lowercase() !in IGNORED }
        fun isContainer(f: File) = f.extension.lowercase().let { it == "zip" || it == "7z" }
        val total = files.sumOf { if (isContainer(it)) 1L else it.length() }.coerceAtLeast(1L)
        var done = 0L
        val found = HashSet<DatRom>()
        val ok = ArrayList<File>()
        val rename = ArrayList<Pair<File, String>>()
        val unknown = ArrayList<File>()
        val index = dat.index

        for (file in files) {
            check()
            progress(file.name, done, total)
            val ext = file.extension.lowercase()
            if (isContainer(file)) {
                val entries = runCatching { if (ext == "zip") zipEntries(file) else sevenZEntries(file) }.getOrNull()
                done += 1
                if (entries.isNullOrEmpty()) {
                    unknown.add(file)
                    continue
                }
                val candidates = entries.map { e -> index["${e.crc}:${e.size}"].orEmpty() }
                if (candidates.any { it.isEmpty() }) {
                    unknown.add(file)
                    continue
                }
                val common = candidates.map { list -> list.map { it.game }.toSet() }.reduce { a, b -> a intersect b }
                val game = common.firstOrNull()
                if (game == null) {
                    unknown.add(file)
                    continue
                }
                candidates.forEach { list -> list.firstOrNull { it.game === game }?.let { found.add(it) } }
                val expected = game.name + "." + file.extension
                if (file.name == expected) ok.add(file) else rename.add(file to expected)
            } else {
                var read = 0L
                val crc = runCatching {
                    Hashing.crc32(file) { n ->
                        check()
                        read += n
                        if (read % (8L shl 20) < n) progress(file.name, done + read, total)
                    }
                }.getOrNull()
                done += file.length()
                val matches = if (crc == null) emptyList() else index["$crc:${file.length()}"].orEmpty()
                if (matches.isEmpty()) {
                    unknown.add(file)
                    continue
                }
                val pick = matches.firstOrNull { it.name.equals(file.name, ignoreCase = true) } ?: matches.first()
                found.add(pick)
                if (file.name == pick.name) ok.add(file) else rename.add(file to pick.name)
            }
        }
        val withRoms = dat.games.filter { it.roms.isNotEmpty() }
        val complete = withRoms.count { g -> g.roms.all { it in found } }
        val missing = withRoms.filter { g -> !g.roms.all { it in found } }.map { it.name }
        progress("Pronto", total, total)
        return DatReport(dat.title, withRoms.size, ok, rename, unknown, complete, missing)
    }
}
