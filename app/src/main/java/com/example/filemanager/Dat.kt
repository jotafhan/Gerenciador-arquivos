package com.example.filemanager

import android.util.Xml
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedInputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset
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

internal class DatGame(var name: String) {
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

/**
 * Lê o XML trocando "&" soltos (que não formam uma entidade como &amp; ou &#39;) por "&amp;".
 * Vários DATs foram editados à mão e têm "Fire & Ice" sem escapar, o que o leitor de XML recusa.
 */
private class AmpersandFixReader(private val src: Reader) : Reader() {
    private val raw = CharArray(1 shl 16)
    private val entity = Regex("&(?:amp|lt|gt|quot|apos|#\\d{1,7}|#[xX][0-9a-fA-F]{1,6});")
    private var pending = ""
    private var pos = 0
    private var carry = ""
    private var eof = false
    private var first = true

    private fun fill(): Boolean {
        if (eof && carry.isEmpty()) return false
        val n = if (eof) -1 else src.read(raw)
        var text: String
        if (n < 0) {
            eof = true
            text = carry
        } else {
            text = carry + String(raw, 0, n)
        }
        carry = ""
        if (first && text.isNotEmpty()) {
            text = text.removePrefix("\uFEFF")
            first = false
        }
        var hold = text.length
        if (!eof) {
            // um "&" perto do fim pode ser o começo de uma entidade cortada: espera o próximo pedaço
            val amp = text.lastIndexOf('&')
            if (amp >= 0 && text.length - amp < 12 && text.indexOf(';', amp) < 0) hold = amp
        }
        carry = text.substring(hold)
        val sb = StringBuilder(hold + 16)
        var i = 0
        while (i < hold) {
            val c = text[i]
            if (c == '&') {
                val m = entity.matchAt(text, i)
                if (m != null) {
                    sb.append(m.value)
                    i += m.value.length
                } else {
                    sb.append("&amp;")
                    i++
                }
            } else {
                sb.append(c)
                i++
            }
        }
        pending = sb.toString()
        pos = 0
        return true
    }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos >= pending.length) {
            if (!fill()) return -1
        }
        val count = minOf(len, pending.length - pos)
        pending.toCharArray(cbuf, off, pos, pos + count)
        pos += count
        return count
    }

    override fun close() = src.close()
}

private fun detectCharset(input: BufferedInputStream): Charset {
    input.mark(512)
    val head = ByteArray(256)
    val n = input.read(head).coerceAtLeast(0)
    input.reset()
    val text = String(head, 0, n, Charsets.ISO_8859_1)
    val name = Regex("""encoding\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.get(1)
    return runCatching { if (name != null) Charset.forName(name) else Charsets.UTF_8 }.getOrDefault(Charsets.UTF_8)
}

internal object DatParser {
    private val BOM_OR_SPACE = setOf(0x20, 0x09, 0x0D, 0x0A, 0xEF, 0xBB, 0xBF, 0xFE, 0xFF)
    private val BLOCK_START = Regex("""^(clrmamepro|header|game|machine|resource|set|emulator)\s*\($""", RegexOption.IGNORE_CASE)
    private val NAME_TOKEN = Regex("""\bname\s+(?:"([^"]*)"|(\S+))""")
    private val CRC_TOKEN = Regex("""\bcrc\s+([0-9A-Fa-f]{1,8})\b""")
    private val SIZE_TOKEN = Regex("""\bsize\s+(\d+)""")
    private val NAME_LINE = Regex("""^name\s+(?:"(.*)"|(\S.*))$""")

    /** Lê DATs em XML (No-Intro, Redump, MAME) e no formato de texto do clrmamepro (libretro-dats). */
    fun parse(file: File): DatFile = if (looksLikeXml(file)) parseXml(file) else parseText(file)

    private fun looksLikeXml(file: File): Boolean {
        val head = ByteArray(1024)
        val n = FileInputStream(file).use { it.read(head) }.coerceAtLeast(0)
        val first = (0 until n).map { head[it].toInt() and 0xFF }.firstOrNull { it !in BOM_OR_SPACE }
        return first == '<'.code
    }

    /** Formato clrmamepro: blocos "game ( ... )" com linhas "rom ( name "x" size 1 crc ABCD )". */
    private fun parseText(file: File): DatFile {
        var title = file.nameWithoutExtension
        val games = ArrayList<DatGame>()
        var current: DatGame? = null
        var inHeader = false
        var collecting: StringBuilder? = null
        var collectingRom = false

        fun addRom(body: String) {
            val g = current ?: return
            val nameMatch = NAME_TOKEN.find(body) ?: return
            val name = nameMatch.groupValues[1].ifEmpty { nameMatch.groupValues[2] }
            val rest = body.substring(nameMatch.range.last + 1)
            val crc = CRC_TOKEN.find(rest)?.groupValues?.get(1)?.lowercase() ?: return
            val size = SIZE_TOKEN.find(rest)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            g.roms.add(DatRom(g, name, size, crc.padStart(8, '0')))
        }

        FileInputStream(file).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim().trimStart('\uFEFF')
                if (line.isEmpty()) continue
                val buf = collecting
                if (buf != null) {
                    if (line == ")") {
                        if (collectingRom) addRom(buf.toString())
                        collecting = null
                    } else {
                        buf.append(' ').append(line)
                    }
                    continue
                }
                val block = BLOCK_START.matchEntire(line)
                when {
                    block != null -> {
                        val kind = block.groupValues[1].lowercase()
                        if (kind == "clrmamepro" || kind == "header") {
                            inHeader = true
                        } else if (kind != "emulator") {
                            val g = DatGame("?")
                            games.add(g)
                            current = g
                            inHeader = false
                        }
                    }
                    line == ")" -> {
                        inHeader = false
                        current = null
                    }
                    line.startsWith("rom (") || line.startsWith("disk (") -> {
                        val isRom = line.startsWith("rom")
                        if (line.endsWith(")")) {
                            if (isRom) addRom(line)
                        } else {
                            collecting = StringBuilder(line)
                            collectingRom = isRom
                        }
                    }
                    line.startsWith("name ") -> {
                        val m = NAME_LINE.matchEntire(line)
                        val value = m?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                        if (value != null) {
                            if (inHeader) title = value else current?.name = value
                        }
                    }
                }
            }
        }
        if (games.isEmpty()) error("Este arquivo não parece um DAT (nenhum jogo encontrado)")
        return DatFile(title, games)
    }

    private fun parseXml(file: File): DatFile {
        val parser = Xml.newPullParser()
        var title = file.nameWithoutExtension
        val games = ArrayList<DatGame>()
        FileInputStream(file).buffered(1 shl 16).use { input ->
            parser.setInput(AmpersandFixReader(InputStreamReader(input, detectCharset(input))))
            var current: DatGame? = null
            var inHeader = false
            try {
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
            } catch (e: XmlPullParserException) {
                error("XML do DAT inválido perto da linha ${e.lineNumber}: ${e.message ?: ""}")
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
