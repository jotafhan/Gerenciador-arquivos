package com.example.filemanager

import android.content.Context
import java.io.File

/**
 * CHD por meio do programa chdman (o mesmo do MAME). O app não traz o chdman: o binário precisa
 * ser colocado em app/src/main/jniLibs/arm64-v8a/libchdman.so antes de compilar (veja o README).
 */
internal object ChdTools {
    private val PERCENT = Regex("""(\d+(?:[.,]\d+)?)%\s+complete""")
    private const val DVD_SIZE = 750L * 1024 * 1024

    /** O chdman empacotado no APK, ou null se não foi incluído. */
    fun binary(context: Context): File? =
        File(context.applicationInfo.nativeLibraryDir, "libchdman.so").takeIf { it.isFile }

    /** Roda o chdman; [onPercent] recebe 0 a 100 do arquivo atual. Devolve (código de saída, últimas linhas). */
    fun run(bin: File, args: List<String>, progress: OpProgress?, onPercent: ((Double) -> Unit)? = null): Pair<Int, String> {
        val process = try {
            ProcessBuilder(listOf(bin.absolutePath) + args).redirectErrorStream(true).start()
        } catch (e: java.io.IOException) {
            error("Não consegui executar o chdman (${e.message}). O binário precisa ser estático para ARM64.")
        }
        val tail = ArrayDeque<String>()
        val line = StringBuilder()
        fun flush() {
            if (line.isEmpty()) return
            val text = line.toString()
            line.setLength(0)
            val m = PERCENT.find(text)
            if (m != null) {
                onPercent?.invoke(m.groupValues[1].replace(',', '.').toDouble())
            } else {
                tail.addLast(text)
                if (tail.size > 60) tail.removeFirst()
            }
        }
        try {
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    progress?.check()
                    val c = reader.read()
                    if (c < 0) break
                    if (c == '\r'.code || c == '\n'.code) flush() else line.append(c.toChar())
                }
            }
            flush()
            return process.waitFor() to tail.joinToString("\n")
        } finally {
            if (process.isAlive) process.destroy()
        }
    }

    private fun lastLine(out: String): String = out.lines().lastOrNull { it.isNotBlank() }.orEmpty()

    /** CUE e GDI viram CHD de CD; ISO grande (mais de 750 MB) vira CHD de DVD. */
    fun compress(bin: File, src: File, dest: File, progress: OpProgress, onPercent: (Double) -> Unit) {
        val command = if (src.extension.equals("iso", ignoreCase = true) && src.length() > DVD_SIZE) "createdvd" else "createcd"
        var ok = false
        try {
            val (code, out) = run(bin, listOf(command, "-i", src.absolutePath, "-o", dest.absolutePath), progress, onPercent)
            if (code != 0) error("chdman falhou ($code): ${lastLine(out)}")
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }

    fun info(bin: File, chd: File): String =
        run(bin, listOf("info", "-i", chd.absolutePath), null).second

    /** Extrai para CUE e BIN (CD) ou ISO (DVD), na pasta [destDir]. */
    fun extract(bin: File, chd: File, destDir: File, progress: OpProgress, onPercent: (Double) -> Unit) {
        val dvd = info(bin, chd).contains("Tag='DVD '")
        val base = chd.nameWithoutExtension
        val outputs = ArrayList<File>()
        var ok = false
        try {
            val args: List<String>
            if (dvd) {
                val iso = FileOps.uniqueTarget(destDir, "$base.iso")
                outputs.add(iso)
                args = listOf("extractdvd", "-i", chd.absolutePath, "-o", iso.absolutePath)
            } else {
                val cue = FileOps.uniqueTarget(destDir, "$base.cue")
                val binFile = File(destDir, cue.nameWithoutExtension + ".bin")
                if (binFile.exists()) error("Já existe ${binFile.name} nesta pasta")
                outputs.add(cue)
                outputs.add(binFile)
                args = listOf("extractcd", "-i", chd.absolutePath, "-o", cue.absolutePath, "-ob", binFile.absolutePath)
            }
            val (code, out) = run(bin, args, progress, onPercent)
            if (code != 0) error("chdman falhou ($code): ${lastLine(out)}")
            ok = true
        } finally {
            if (!ok) outputs.forEach { it.delete() }
        }
    }

    fun verify(bin: File, chd: File, progress: OpProgress, onPercent: (Double) -> Unit) {
        val (code, out) = run(bin, listOf("verify", "-i", chd.absolutePath), progress, onPercent)
        if (code != 0) error("Verificação falhou ($code): ${lastLine(out)}")
    }
}
