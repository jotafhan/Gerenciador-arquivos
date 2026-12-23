package com.example.filemanager

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.text.Normalizer
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Arquivos escolhidos no navegador para a tela de ferramentas de disco. */
object DiscHub {
    var files: List<File> = emptyList()
    var folder: File? = null
}

/**
 * Ferramentas para imagens de disco, em Kotlin puro: ISO e CSO (CISO), mesclar BINs de uma CUE
 * e playlists .m3u para jogos de vários discos.
 */
internal object DiscTools {
    const val BLOCK = 2048
    private val M3U_EXTENSIONS = setOf("cue", "chd", "iso", "cso", "pbp", "gdi")

    // ------------------------------------------------------------------ arquivos

    /** Lista os arquivos dos itens dados (pastas: um nível, ou tudo se [recursive]). Ignora ocultos. */
    fun walk(roots: List<File>, recursive: Boolean): List<File> {
        val out = ArrayList<File>()
        for (r in roots) {
            if (r.isFile) {
                out.add(r)
                continue
            }
            r.walkTopDown()
                .maxDepth(if (recursive) 12 else 1)
                .onEnter { !it.name.startsWith(".") || it == r }
                .filter { it.isFile && !it.name.startsWith(".") }
                .forEach { out.add(it) }
        }
        return out.distinctBy { it.absolutePath }
    }

    private class SeqWriter(file: File) : Closeable {
        private val raf = RandomAccessFile(file, "rw")
        private val buf = ByteArray(1 shl 20)
        private var fill = 0

        init {
            raf.setLength(0)
        }

        fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var n = len
            while (n > 0) {
                if (fill == buf.size) flush()
                val c = minOf(n, buf.size - fill)
                System.arraycopy(b, o, buf, fill, c)
                fill += c
                o += c
                n -= c
            }
        }

        fun flush() {
            if (fill > 0) {
                raf.write(buf, 0, fill)
                fill = 0
            }
        }

        fun writeAt(pos: Long, data: ByteArray) {
            flush()
            raf.seek(pos)
            raf.write(data)
        }

        override fun close() {
            try {
                flush()
            } finally {
                raf.close()
            }
        }
    }

    private class CachedReader(private val raf: RandomAccessFile) {
        private val cache = ByteArray(1 shl 20)
        private var start = -1L
        private var len = 0

        fun read(pos: Long, dst: ByteArray, count: Int) {
            var p = pos
            var o = 0
            while (o < count) {
                if (start < 0 || p < start || p >= start + len) {
                    raf.seek(p)
                    val n = raf.read(cache, 0, cache.size)
                    if (n <= 0) throw EOFException("Arquivo CSO incompleto")
                    start = p
                    len = n
                }
                val off = (p - start).toInt()
                val c = minOf(count - o, len - off)
                System.arraycopy(cache, off, dst, o, c)
                p += c
                o += c
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, len: Int) {
        var o = 0
        while (o < len) {
            val n = input.read(buf, o, len - o)
            if (n < 0) throw EOFException("Arquivo menor do que o esperado")
            o += n
        }
    }

    // ------------------------------------------------------------------ ISO -> CSO

    /** Cria um CSO (CISO v1, blocos de 2048 bytes, deflate). [level] vai de 1 (rápido) a 9 (menor). */
    fun isoToCso(src: File, dest: File, level: Int, progress: OpProgress) {
        val total = src.length()
        val blocks = ((total + BLOCK - 1) / BLOCK).toInt()
        val headerSize = 24
        val indexBytes = (blocks + 1) * 4L
        // Desloca os endereços (align) só se o arquivo for grande demais para caber em 31 bits
        var shift = 0
        while (shift < 12) {
            val pad = (1L shl shift) - 1
            val worst = headerSize + indexBytes + total + blocks.toLong() * pad + pad
            if ((worst shr shift) <= 0x7FFFFFFFL) break
            shift++
        }
        val mask = (1L shl shift) - 1
        val index = IntArray(blocks + 1)
        val inBuf = ByteArray(BLOCK)
        val outBuf = ByteArray(BLOCK * 2 + 64)
        val zeros = ByteArray(1 shl 12)
        val deflater = Deflater(level.coerceIn(1, 9), true)
        var ok = false
        try {
            SeqWriter(dest).use { out ->
                val placeholder = headerSize + indexBytes.toInt()
                out.write(ByteArray(placeholder), 0, placeholder)
                var pos = headerSize + indexBytes
                FileInputStream(src).buffered(1 shl 20).use { input ->
                    for (i in 0 until blocks) {
                        progress.check()
                        val len = minOf(BLOCK.toLong(), total - i.toLong() * BLOCK).toInt()
                        readFully(input, inBuf, len)
                        val pad = ((mask + 1) - (pos and mask)) and mask
                        if (pad > 0) {
                            out.write(zeros, 0, pad.toInt())
                            pos += pad
                        }
                        deflater.reset()
                        deflater.setInput(inBuf, 0, len)
                        deflater.finish()
                        var clen = 0
                        while (!deflater.finished() && clen < outBuf.size) {
                            clen += deflater.deflate(outBuf, clen, outBuf.size - clen)
                        }
                        val plain = !deflater.finished() || clen >= len
                        val entry = (pos shr shift).toInt()
                        if (plain) {
                            index[i] = entry or Int.MIN_VALUE
                            out.write(inBuf, 0, len)
                            pos += len
                        } else {
                            index[i] = entry
                            out.write(outBuf, 0, clen)
                            pos += clen
                        }
                        progress.done += len
                    }
                }
                val padEnd = ((mask + 1) - (pos and mask)) and mask
                if (padEnd > 0) {
                    out.write(zeros, 0, padEnd.toInt())
                    pos += padEnd
                }
                index[blocks] = (pos shr shift).toInt()
                val head = ByteBuffer.allocate(headerSize + (blocks + 1) * 4).order(ByteOrder.LITTLE_ENDIAN)
                head.put("CISO".toByteArray(Charsets.ISO_8859_1))
                head.putInt(headerSize)
                head.putLong(total)
                head.putInt(BLOCK)
                head.put(1.toByte())
                head.put(shift.toByte())
                head.put(0.toByte())
                head.put(0.toByte())
                for (v in index) head.putInt(v)
                out.writeAt(0, head.array())
            }
            ok = true
        } finally {
            deflater.end()
            if (!ok) dest.delete()
        }
    }

    // ------------------------------------------------------------------ CSO -> ISO

    /** Tamanho que o ISO terá (lido do cabeçalho do CSO); se não der, o tamanho do próprio arquivo. */
    fun csoOriginalSize(file: File): Long = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(24)
            raf.readFully(head)
            ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getLong(8)
        }
    }.getOrDefault(file.length())

    fun csoToIso(src: File, dest: File, progress: OpProgress) {
        var ok = false
        try {
            RandomAccessFile(src, "r").use { raf ->
                val head = ByteArray(24)
                raf.readFully(head)
                val magic = String(head, 0, 4, Charsets.ISO_8859_1)
                if (magic == "ZISO") error("Este é um ZSO (compressão LZ4), que ainda não é suportado")
                if (magic != "CISO") error("Não é um arquivo CSO válido")
                val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                val total = bb.getLong(8)
                val block = bb.getInt(16)
                val shift = head[21].toInt() and 0xFF
                // O campo "tamanho do cabeçalho" vem zerado em vários CSOs antigos: o índice
                // começa sempre logo depois dos 24 bytes do cabeçalho.
                if (block <= 0 || block > (1 shl 20) || total < 0 || shift > 20) {
                    error("Cabeçalho do CSO inválido (bloco $block, tamanho $total, alinhamento $shift)")
                }
                val blocks = ((total + block - 1) / block).toInt()
                if (24L + (blocks + 1) * 4L > raf.length()) error("Arquivo CSO incompleto (sem índice)")
                raf.seek(24L)
                val idxBytes = ByteArray((blocks + 1) * 4)
                raf.readFully(idxBytes)
                val idx = IntArray(blocks + 1)
                ByteBuffer.wrap(idxBytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(idx)

                val reader = CachedReader(raf)
                val inflater = Inflater(true)
                val plainBuf = ByteArray(block)
                var comp = ByteArray(block * 2 + 64)
                try {
                    BufferedOutputStream(FileOutputStream(dest), 1 shl 20).use { out ->
                        for (i in 0 until blocks) {
                            progress.check()
                            val e0 = idx[i]
                            val pos = (e0.toLong() and 0x7FFFFFFFL) shl shift
                            val next = (idx[i + 1].toLong() and 0x7FFFFFFFL) shl shift
                            val stored = next - pos
                            val outLen = minOf(block.toLong(), total - i.toLong() * block).toInt()
                            if (stored < 0 || stored > (1 shl 24)) error("Índice do CSO inválido (bloco $i)")
                            if (e0 < 0) {
                                reader.read(pos, plainBuf, outLen)
                                out.write(plainBuf, 0, outLen)
                            } else {
                                val s = stored.toInt()
                                if (s + 1 > comp.size) comp = ByteArray(s + 1)
                                reader.read(pos, comp, s)
                                comp[s] = 0 // byte extra que o Inflater sem cabeçalho às vezes pede
                                inflater.reset()
                                inflater.setInput(comp, 0, s + 1)
                                var n = 0
                                while (n < outLen) {
                                    val r = inflater.inflate(plainBuf, n, outLen - n)
                                    if (r == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break
                                    n += r
                                }
                                if (n != outLen) error("Bloco $i do CSO corrompido")
                                out.write(plainBuf, 0, outLen)
                            }
                            progress.done += outLen
                        }
                    }
                } finally {
                    inflater.end()
                }
            }
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }

    // ------------------------------------------------------------------ mesclar BINs

    class CueTrack(val trackLine: String, val mode: String, val body: List<String>)
    class CueFile(val name: String, val tracks: List<CueTrack>)
    class CueSheet(val cue: File, val charset: Charset, val preamble: List<String>, val files: List<CueFile>)

    private val FILE_RE = Regex("""^FILE\s+(?:"(.*)"|(\S+))\s+(\S+)\s*$""", RegexOption.IGNORE_CASE)
    private val INDEX_RE = Regex("""^INDEX\s+(\d+)\s+(\d+):(\d+):(\d+)""", RegexOption.IGNORE_CASE)

    fun parseCue(cue: File): CueSheet {
        val bytes = cue.readBytes()
        var charset: Charset = Charsets.UTF_8
        var text = String(bytes, charset)
        if (text.indexOf('\uFFFD') >= 0) {
            charset = Charsets.ISO_8859_1
            text = String(bytes, charset)
        }
        text = text.removePrefix("\uFEFF") // CUEs salvas pelo Bloco de Notas começam com BOM
        val preamble = ArrayList<String>()
        val files = ArrayList<CueFile>()
        var fileName: String? = null
        var tracks = ArrayList<CueTrack>()
        var trackLine: String? = null
        var trackMode = ""
        var body = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim { it.isWhitespace() || it == '\uFEFF' || it == '\u00A0' }
            if (line.isEmpty()) continue
            val upper = line.uppercase()
            when {
                upper.startsWith("FILE ") -> {
                    if (trackLine != null) {
                        tracks.add(CueTrack(trackLine, trackMode, body))
                        trackLine = null
                        body = ArrayList()
                    }
                    if (fileName != null) {
                        files.add(CueFile(fileName, tracks))
                        tracks = ArrayList()
                    }
                    val m = FILE_RE.matchEntire(line) ?: error("Linha FILE inválida: $line")
                    if (!m.groupValues[3].equals("BINARY", ignoreCase = true)) {
                        error("Só arquivos BINARY são suportados (${m.groupValues[3]})")
                    }
                    fileName = m.groupValues[1].ifEmpty { m.groupValues[2] }
                }
                upper.startsWith("TRACK ") -> {
                    if (trackLine != null) {
                        tracks.add(CueTrack(trackLine, trackMode, body))
                        body = ArrayList()
                    }
                    trackLine = line
                    trackMode = line.split(Regex("\\s+")).getOrElse(2) { "MODE2/2352" }
                }
                fileName == null -> preamble.add(line)
                trackLine != null -> body.add(line)
            }
        }
        if (trackLine != null) tracks.add(CueTrack(trackLine, trackMode, body))
        if (fileName != null) files.add(CueFile(fileName, tracks))
        return CueSheet(cue, charset, preamble, files)
    }

    private fun sameName(a: String, b: String): Boolean =
        Normalizer.normalize(a, Normalizer.Form.NFC)
            .equals(Normalizer.normalize(b, Normalizer.Form.NFC), ignoreCase = true)

    /** Acha o BIN citado na CUE: exato, sem diferença de maiúsculas/acentos, ou só pelo nome na pasta da CUE. */
    private fun resolve(dir: File, name: String): File? {
        val clean = name.replace('\\', '/')
        val direct = File(dir, clean)
        if (direct.isFile) return direct
        val parent = direct.parentFile
        val inParent = parent?.listFiles()?.firstOrNull { it.isFile && sameName(it.name, direct.name) }
        if (inParent != null) return inParent
        // caminho absoluto ou de outro computador: tenta só o nome do arquivo ao lado da CUE
        val justName = clean.substringAfterLast('/')
        return dir.listFiles()?.firstOrNull { it.isFile && sameName(it.name, justName) }
    }

    fun missingFiles(sheet: CueSheet): List<String> {
        val dir = sheet.cue.parentFile ?: return sheet.files.map { it.name }
        return sheet.files.filter { resolve(dir, it.name) == null }.map { it.name }
    }

    class CueScan(val total: Int, val single: Int, val merges: List<CueSheet>, val issues: List<String>)

    /** Examina as CUEs: quais dá para mesclar e por que as outras não dá. */
    fun scanCues(cues: List<File>): CueScan {
        var single = 0
        val merges = ArrayList<CueSheet>()
        val issues = ArrayList<String>()
        for (c in cues) {
            try {
                val sheet = parseCue(c)
                if (sheet.files.size < 2) {
                    single++
                    continue
                }
                val missing = missingFiles(sheet)
                if (missing.isNotEmpty()) {
                    issues.add("${c.name}: não achei ${missing.first()}" + if (missing.size > 1) " e mais ${missing.size - 1}" else "")
                } else {
                    merges.add(sheet)
                }
            } catch (e: Exception) {
                issues.add("${c.name}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return CueScan(cues.size, single, merges, issues)
    }

    /** Soma dos tamanhos dos BINs da CUE (0 se algum não existir). */
    fun sheetBytes(sheet: CueSheet): Long {
        val dir = sheet.cue.parentFile ?: return 0L
        var sum = 0L
        for (f in sheet.files) {
            val file = resolve(dir, f.name) ?: return 0L
            sum += file.length()
        }
        return sum
    }

    private fun sectorSize(mode: String): Int = when (mode.uppercase()) {
        "MODE1/2048" -> 2048
        "MODE2/2336", "CDI/2336" -> 2336
        "CDG" -> 2448
        else -> 2352 // MODE1/2352, MODE2/2352, AUDIO, CDI/2352
    }

    private fun shiftIndex(line: String, offsetSectors: Long): String {
        val m = INDEX_RE.find(line) ?: return line
        val num = m.groupValues[1]
        val mm = m.groupValues[2].toLong()
        val ss = m.groupValues[3].toLong()
        val ff = m.groupValues[4].toLong()
        val frames = offsetSectors + (mm * 60 + ss) * 75 + ff
        val minutes = frames / (75 * 60)
        val seconds = (frames / 75) % 60
        val rest = frames % 75
        return String.format("INDEX %s %02d:%02d:%02d", num, minutes, seconds, rest)
    }

    private fun copyInto(src: File, out: OutputStream, progress: OpProgress) {
        FileInputStream(src).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                progress.check()
                progress.done += n
            }
        }
    }

    /**
     * Junta todos os BINs da CUE num só e grava uma CUE nova (com os INDEX recalculados).
     * Os arquivos novos ficam em [outDir] com o nome [outBase].
     */
    fun mergeBins(sheet: CueSheet, outBase: String, outDir: File, progress: OpProgress): Pair<File, File> {
        val dir = sheet.cue.parentFile ?: error("Pasta da CUE não encontrada")
        if (sheet.files.size < 2) error("Esta CUE já usa um BIN só")
        val sources = sheet.files.map { resolve(dir, it.name) ?: error("Arquivo não encontrado: ${it.name}") }
        if (!outDir.isDirectory && !outDir.mkdirs()) error("Não foi possível criar a pasta ${outDir.name}")
        val binOut = File(outDir, "$outBase.bin")
        val cueOut = File(outDir, "$outBase.cue")
        if (binOut.exists() || cueOut.exists()) error("Já existe $outBase.bin ou .cue em ${outDir.name}")

        val lines = ArrayList<String>()
        lines.addAll(sheet.preamble)
        lines.add("FILE \"${binOut.name}\" BINARY")
        var ok = false
        try {
            BufferedOutputStream(FileOutputStream(binOut), 1 shl 20).use { out ->
                var offset = 0L // em setores
                sheet.files.forEachIndexed { i, cf ->
                    progress.label = sources[i].name
                    for (t in cf.tracks) {
                        lines.add("  " + t.trackLine)
                        for (b in t.body) lines.add("    " + shiftIndex(b, offset))
                    }
                    copyInto(sources[i], out, progress)
                    offset += sources[i].length() / sectorSize(cf.tracks.firstOrNull()?.mode ?: "MODE2/2352")
                }
            }
            cueOut.writeText(lines.joinToString("\r\n") + "\r\n", sheet.charset)
            ok = true
        } finally {
            if (!ok) {
                binOut.delete()
                cueOut.delete()
            }
        }
        return binOut to cueOut
    }

    /** Apaga a CUE e os BINs originais (depois de mesclar). */
    fun deleteOriginals(sheet: CueSheet) {
        val dir = sheet.cue.parentFile ?: return
        sheet.files.forEach { resolve(dir, it.name)?.delete() }
        sheet.cue.delete()
    }

    // ------------------------------------------------------------------ .m3u

    class M3uPlan(val dir: File, val name: String, val discs: List<File>)

    private val DISC_TAG = Regex(
        """\s*[\(\[]\s*(?:disc|disk|cd)\s*(\d+)(?:\s*(?:of|de)\s*\d+)?\s*[\)\]]\s*""",
        RegexOption.IGNORE_CASE
    )
    private val SPACES = Regex("\\s+")

    private fun priority(f: File): Int = when (f.extension.lowercase()) {
        "chd" -> 0
        "cue" -> 1
        "gdi" -> 2
        "iso" -> 3
        "cso" -> 4
        else -> 5
    }

    /**
     * Agrupa discos "(Disc 1)", "(Disc 2)"... do mesmo jogo na mesma pasta. Com [forceSingle]
     * (itens escolhidos à mão) e nenhum grupo achado, junta tudo numa playlist só.
     */
    fun planM3u(files: List<File>, forceSingle: Boolean): List<M3uPlan> {
        val images = files.filter { it.isFile && it.extension.lowercase() in M3U_EXTENSIONS }
        val groups = LinkedHashMap<String, MutableList<Pair<Int, File>>>()
        val names = HashMap<String, String>()
        for (f in images) {
            val base = f.nameWithoutExtension
            val m = DISC_TAG.find(base) ?: continue
            val disc = m.groupValues[1].toIntOrNull() ?: continue
            val key = base.replaceRange(m.range, " ").replace(SPACES, " ").trim()
            val id = f.parentFile?.absolutePath + "|" + key.lowercase()
            groups.getOrPut(id) { ArrayList() }.add(disc to f)
            names.putIfAbsent(id, key)
        }
        val plans = ArrayList<M3uPlan>()
        for ((id, list) in groups) {
            val sorted = list.sortedWith(compareBy<Pair<Int, File>>({ it.first }, { priority(it.second) }))
            val discs = sorted.distinctBy { it.first }.map { it.second }
            val name = names[id].orEmpty()
            val dir = discs.firstOrNull()?.parentFile
            if (discs.size >= 2 && name.isNotEmpty() && dir != null) plans.add(M3uPlan(dir, name, discs))
        }
        if (plans.isEmpty() && forceSingle && images.size >= 2) {
            val sorted = images.sortedBy { it.name.lowercase() }
            val first = sorted.first()
            val dir = first.parentFile
            val base = first.nameWithoutExtension
            val tag = DISC_TAG.find(base)
            val name = if (tag != null) base.replaceRange(tag.range, " ").replace(SPACES, " ").trim() else base
            if (dir != null) plans.add(M3uPlan(dir, name.ifEmpty { base }, sorted))
        }
        return plans
    }

    /** Grava a playlist. Devolve false se já existia uma com esse nome (não sobrescreve). */
    fun writeM3u(plan: M3uPlan): Boolean {
        val out = File(plan.dir, plan.name + ".m3u")
        if (out.exists()) return false
        out.writeText(plan.discs.joinToString("\n") { it.name } + "\n", Charsets.UTF_8)
        return true
    }
}
