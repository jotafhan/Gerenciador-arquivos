package com.example.filemanager

import android.content.Context
import java.io.File
import java.util.Locale

internal enum class RenameMode(val label: String) {
    NAME("Nome"),
    FULL("Nome completo"),
    EXT("Extensão"),
    REGEX("Regex")
}

internal class RenameOptions(
    val mode: RenameMode,
    val text: String,
    val upper: Boolean,
    val lower: Boolean,
    val capitalize: Boolean,
    val remove: String,
    val numberFormat: String,
    val start: Int,
    val prefix: Boolean
)

/** Renomear vários itens de uma vez (nome, nome completo, extensão ou regex). */
internal object RenameTools {
    private fun split(file: File): Pair<String, String> =
        if (file.isDirectory) file.name to "" else splitName(file.name)

    private fun splitName(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) name to "" else name.substring(0, dot) to name.substring(dot + 1)
    }

    private fun capitalizeWords(s: String): String {
        val sb = StringBuilder()
        var start = true
        for (c in s) {
            if (c.isLetterOrDigit()) {
                sb.append(if (start) c.uppercaseChar() else c.lowercaseChar())
                start = false
            } else {
                sb.append(c)
                start = true
            }
        }
        return sb.toString()
    }

    private fun transform(s: String, o: RenameOptions): String {
        var r = s
        if (o.remove.isNotEmpty()) r = r.filter { it !in o.remove }
        r = when {
            o.upper -> r.uppercase()
            o.lower -> r.lowercase()
            o.capitalize -> capitalizeWords(r)
            else -> r
        }
        return r
    }

    private fun numberText(o: RenameOptions, index: Int): String {
        val n = o.start + index
        val f = o.numberFormat.ifEmpty { "(%d)" }
        return if ('%' in f) {
            runCatching { String.format(Locale.ROOT, f, n) }.getOrDefault("($n)")
        } else {
            f + n
        }
    }

    private fun clean(candidate: String, original: String): String {
        val c = candidate.replace('/', '_').trim()
        return if (c.isEmpty() || c == "." || c == "..") original else c
    }

    /** O novo nome completo de [file] (igual ao antigo se nada mudar). */
    fun newName(file: File, index: Int, total: Int, o: RenameOptions): String {
        if (o.mode == RenameMode.REGEX) {
            val slash = o.text.indexOf('/')
            val pattern = if (slash >= 0) o.text.substring(0, slash) else o.text
            val replacement = if (slash >= 0) o.text.substring(slash + 1) else ""
            if (pattern.isEmpty()) return file.name
            val replaced = runCatching { Regex(pattern).replace(file.name, replacement) }.getOrDefault(file.name)
            return clean(transform(replaced, o), file.name)
        }
        var (base, ext) = split(file)
        when (o.mode) {
            RenameMode.NAME -> {
                if (o.text.isNotEmpty()) base = o.text
                base = transform(base, o)
            }
            RenameMode.FULL -> {
                if (o.text.isNotEmpty()) {
                    val (b, e) = splitName(o.text)
                    base = b
                    ext = e
                }
                base = transform(base, o)
                ext = transform(ext, o)
            }
            RenameMode.EXT -> {
                if (o.text.isNotEmpty()) ext = o.text.trimStart('.')
                ext = transform(ext, o)
            }
            RenameMode.REGEX -> {}
        }
        // O número só entra quando o nome é trocado e há mais de um item (para não repetir nomes)
        if ((o.mode == RenameMode.NAME || o.mode == RenameMode.FULL) && o.text.isNotEmpty() && total > 1) {
            val n = numberText(o, index)
            base = if (o.prefix) n + base else base + n
        }
        val full = if (ext.isNotEmpty()) "$base.$ext" else base
        return clean(full, file.name)
    }

    private fun ordered(files: List<File>): List<File> = files.sortedBy { it.name.lowercase() }

    /** Até [limit] pares (nome antigo, nome novo) que realmente mudam. */
    fun preview(files: List<File>, o: RenameOptions, limit: Int): List<Pair<String, String>> {
        val list = ordered(files)
        val out = ArrayList<Pair<String, String>>()
        for ((i, f) in list.withIndex()) {
            val n = newName(f, i, list.size, o)
            if (n != f.name) out.add(f.name to n)
            if (out.size >= limit) break
        }
        return out
    }

    /** Renomeia um item. Devolve o erro, ou null se deu certo. Nome já usado vira "nome (1)". */
    fun renameFile(file: File, newName: String): String? {
        val parent = file.parentFile ?: return "Pasta não encontrada"
        if (newName == file.name) return null
        if (newName.equals(file.name, ignoreCase = true)) {
            // só mudou maiúsculas/minúsculas: em sistemas que ignoram isso, passa por um nome temporário
            val temp = File(parent, file.name + ".ark-tmp")
            if (!file.renameTo(temp)) return "Não foi possível renomear ${file.name}"
            return if (temp.renameTo(File(parent, newName))) null else {
                temp.renameTo(file)
                "Não foi possível renomear ${file.name}"
            }
        }
        var dest = File(parent, newName)
        if (dest.exists()) dest = FileOps.uniqueTarget(parent, newName)
        return if (file.renameTo(dest)) null else "Não foi possível renomear ${file.name}"
    }

    /** Aplica a todos os itens. Devolve a lista de erros. */
    fun apply(files: List<File>, o: RenameOptions): List<String> {
        val list = ordered(files)
        val errors = ArrayList<String>()
        for ((i, f) in list.withIndex()) {
            val n = newName(f, i, list.size, o)
            if (n == f.name) continue
            renameFile(f, n)?.let { errors.add(it) }
        }
        return errors
    }
}

/** Últimos textos usados no campo do renomear (aparecem na seta do campo). */
internal object RenameHistory {
    private const val KEY = "rename_history"

    fun load(context: Context): List<String> =
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
            .split('\n').filter { it.isNotEmpty() }

    fun add(context: Context, value: String) {
        if (value.isEmpty() || '\n' in value) return
        val list = (listOf(value) + load(context).filter { it != value }).take(10)
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString(KEY, list.joinToString("\n")).apply()
    }
}
