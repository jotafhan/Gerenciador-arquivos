package com.example.filemanager

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

internal class SyncOptions(
    val localFolder: File,
    val upload: Boolean,      // true: celular -> servidor; false: servidor -> celular
    val recursive: Boolean,
    val mirror: Boolean,      // apagar no destino o que não existe na origem
    val useDate: Boolean      // também copiar quando a origem é mais nova
)

internal class SyncItem(
    val rel: String,
    val size: Long,
    val isDir: Boolean,
    val file: File?,
    val entry: RemoteEntry?
)

internal class SyncPlan(
    val options: SyncOptions,
    val remoteRoot: String,
    val copies: List<SyncItem>,
    val deletes: List<SyncItem>,
    val same: Int,
    val bytes: Long
)

/** Sincroniza uma pasta do celular com uma pasta do servidor: copia só o que falta ou mudou. */
internal object SyncTools {
    private fun needsCopy(srcSize: Long, srcMod: Long, dstSize: Long, dstMod: Long, useDate: Boolean): Boolean =
        srcSize != dstSize || (useDate && srcMod > 0 && dstMod > 0 && srcMod > dstMod + 2000)

    /** Compara as duas pastas (sem copiar nada). [check] deve lançar exceção se o usuário cancelou. */
    fun plan(client: RemoteClient, o: SyncOptions, remoteRoot: String, check: () -> Unit): SyncPlan {
        val remote = LinkedHashMap<String, RemoteEntry>()
        fun walkRemote(dir: String, prefix: String) {
            check()
            for (e in client.list(dir)) {
                if (e.name.startsWith(".")) continue
                val rel = if (prefix.isEmpty()) e.name else "$prefix/${e.name}"
                remote[rel] = e
                if (e.isDir && o.recursive) walkRemote(e.path, rel)
            }
        }
        walkRemote(remoteRoot, "")

        val local = LinkedHashMap<String, File>()
        fun walkLocal(dir: File, prefix: String) {
            check()
            for (f in dir.listFiles().orEmpty()) {
                if (f.name.startsWith(".")) continue
                val rel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                local[rel] = f
                if (f.isDirectory && o.recursive) walkLocal(f, rel)
            }
        }
        if (o.localFolder.isDirectory) walkLocal(o.localFolder, "")

        val copies = ArrayList<SyncItem>()
        var deletes = ArrayList<SyncItem>()
        var same = 0
        var bytes = 0L
        if (o.upload) {
            for ((rel, f) in local) {
                if (f.isDirectory) continue
                val r = remote[rel]
                if (r == null || r.isDir || needsCopy(f.length(), f.lastModified(), r.size, r.modified, o.useDate)) {
                    copies.add(SyncItem(rel, f.length(), false, f, null))
                    bytes += f.length()
                } else {
                    same++
                }
            }
            if (o.mirror) {
                for ((rel, e) in remote) if (!local.containsKey(rel)) deletes.add(SyncItem(rel, e.size, e.isDir, null, e))
            }
        } else {
            for ((rel, e) in remote) {
                if (e.isDir) continue
                val f = local[rel]
                if (f == null || f.isDirectory || needsCopy(e.size, e.modified, f.length(), f.lastModified(), o.useDate)) {
                    copies.add(SyncItem(rel, e.size, false, null, e))
                    bytes += e.size
                } else {
                    same++
                }
            }
            if (o.mirror) {
                for ((rel, f) in local) if (!remote.containsKey(rel)) deletes.add(SyncItem(rel, f.length(), f.isDirectory, f, null))
            }
        }
        // Apagar uma pasta já apaga o que está dentro dela: tira os itens filhos da lista
        val deletedDirs = deletes.filter { it.isDir }.map { it.rel + "/" }
        deletes = ArrayList(deletes.filter { item -> deletedDirs.none { item.rel.startsWith(it) } })
        deletes.sortByDescending { it.rel.length }
        return SyncPlan(o, remoteRoot, copies, deletes, same, bytes)
    }

    private fun ensureRemoteDirs(client: RemoteClient, root: String, rel: String, made: MutableSet<String>) {
        var current = root
        for (part in rel.split('/').dropLast(1)) {
            current = joinRemote(current, part)
            if (made.add(current)) runCatching { client.mkdir(current) } // pode já existir
        }
    }

    /** Executa o plano. Erros em arquivos soltos não param tudo; no fim vira uma mensagem só. */
    fun execute(client: RemoteClient, plan: SyncPlan, storage: File, p: OpProgress) {
        val errors = ArrayList<String>()
        val made = HashSet<String>()
        p.total = plan.bytes
        for (item in plan.copies) {
            p.check()
            p.label = item.rel
            try {
                if (plan.options.upload) {
                    ensureRemoteDirs(client, plan.remoteRoot, item.rel, made)
                    val src = item.file ?: continue
                    FileInputStream(src).use { client.upload(it, joinRemote(plan.remoteRoot, item.rel), item.size, p) }
                } else {
                    val entry = item.entry ?: continue
                    val dest = File(plan.options.localFolder, item.rel)
                    dest.parentFile?.mkdirs()
                    val part = File(dest.parentFile, dest.name + ".part")
                    try {
                        FileOutputStream(part).use { client.download(entry.path, it, p) }
                        if (dest.exists()) dest.delete()
                        if (!part.renameTo(dest)) error("Não consegui gravar ${dest.name}")
                        if (entry.modified > 0) dest.setLastModified(entry.modified)
                    } finally {
                        part.delete()
                    }
                }
            } catch (e: OperationCancelledException) {
                throw e
            } catch (e: Exception) {
                errors.add("${item.rel}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        for (item in plan.deletes) {
            p.check()
            p.label = item.rel
            try {
                if (plan.options.upload) {
                    client.delete(item.entry ?: continue)
                } else {
                    Trash.moveToTrash(storage, item.file ?: continue)
                }
            } catch (e: OperationCancelledException) {
                throw e
            } catch (e: Exception) {
                errors.add("apagar ${item.rel}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (errors.isNotEmpty()) error("${errors.size} falha(s): " + errors.take(3).joinToString("; "))
    }
}
