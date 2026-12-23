package com.example.filemanager

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Protocol(val label: String, val defaultPort: Int) {
    FTP("FTP", 21),
    SFTP("SFTP", 22),
    SMB("SMB", 445),
    WEBDAV("WebDAV", 443)
}

/**
 * Uma conexão salva. No WebDAV o campo [host] guarda o endereço completo (https://servidor/pasta).
 * [share] e [domain] só valem para SMB; [secure] só para FTP (FTPS).
 */
data class Connection(
    val id: String,
    val name: String,
    val protocol: Protocol,
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
    val share: String,
    val domain: String,
    val secure: Boolean
)

/** Guarda senhas cifradas com uma chave do Android Keystore (AES-256-GCM). */
internal object SecretStore {
    private const val ALIAS = "ark_gerenciador_secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(cipher.iv + data, Base64.NO_WRAP)
        }.getOrDefault("")
    }

    fun decrypt(text: String): String {
        if (text.isEmpty()) return ""
        return runCatching {
            val raw = Base64.decode(text, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        }.getOrDefault("")
    }
}

/** Lista de conexões salvas (senhas cifradas). */
object ConnectionStore {
    private const val PREFS = "network"
    private const val KEY = "connections"
    val items = mutableStateListOf<Connection>()
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        items.addAll(read(context))
    }

    private fun read(context: Context): List<Connection> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val out = ArrayList<Connection>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                out.add(
                    Connection(
                        id = o.getString("id"),
                        name = o.optString("name"),
                        protocol = runCatching { Protocol.valueOf(o.optString("protocol")) }
                            .getOrDefault(Protocol.FTP),
                        host = o.optString("host"),
                        port = o.optInt("port", 21),
                        user = o.optString("user"),
                        password = SecretStore.decrypt(o.optString("pw")),
                        share = o.optString("share"),
                        domain = o.optString("domain"),
                        secure = o.optBoolean("secure", false)
                    )
                )
            }
        }
        return out
    }

    private fun save(context: Context) {
        val array = JSONArray()
        items.forEach { c ->
            val o = JSONObject()
            o.put("id", c.id)
            o.put("name", c.name)
            o.put("protocol", c.protocol.name)
            o.put("host", c.host)
            o.put("port", c.port)
            o.put("user", c.user)
            o.put("pw", SecretStore.encrypt(c.password))
            o.put("share", c.share)
            o.put("domain", c.domain)
            o.put("secure", c.secure)
            array.put(o)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun upsert(context: Context, c: Connection) {
        val i = items.indexOfFirst { it.id == c.id }
        if (i >= 0) items[i] = c else items.add(c)
        save(context)
    }

    fun remove(context: Context, id: String) {
        items.removeAll { it.id == id }
        save(context)
    }
}

/** Itens copiados no navegador local (publicados para a tela de rede poder "colar" = enviar). */
class LocalClip(val paths: List<String>, val move: Boolean)

/** Itens copiados na rede (para "colar" numa pasta do celular = baixar). */
class RemoteClip(val connection: Connection, val entries: List<RemoteEntry>)

object TransferHub {
    var localClip by mutableStateOf<LocalClip?>(null)
    var remoteClip by mutableStateOf<RemoteClip?>(null)

    /** Conexão a abrir assim que a tela de Rede aparecer (usado por "Enviar para..."). */
    var openConnectionId: String? = null
}

/** Envio e download de vários itens (arquivos e pastas), com progresso e cancelamento. */
object RemoteTransfer {
    fun remoteTotal(client: RemoteClient, entries: List<RemoteEntry>, progress: OpProgress? = null): Long {
        var total = 0L
        fun walk(list: List<RemoteEntry>) {
            for (e in list) {
                progress?.check()
                if (e.isDir) walk(client.list(e.path)) else total += e.size
            }
        }
        walk(entries)
        return total
    }

    fun localTotal(files: List<File>): Long =
        files.sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    fun download(client: RemoteClient, entries: List<RemoteEntry>, destDir: File, progress: OpProgress) {
        for (e in entries) downloadOne(client, e, destDir, progress)
    }

    private fun downloadOne(client: RemoteClient, e: RemoteEntry, destDir: File, progress: OpProgress) {
        progress.check()
        if (e.isDir) {
            val dir = FileOps.uniqueTarget(destDir, e.name)
            if (!dir.mkdirs()) error("Não foi possível criar a pasta ${dir.name}")
            for (child in client.list(e.path)) downloadOne(client, child, dir, progress)
        } else {
            val target = FileOps.uniqueTarget(destDir, e.name)
            progress.label = e.name
            try {
                FileOutputStream(target).use { out -> client.download(e.path, out, progress) }
            } catch (ex: Exception) {
                target.delete()
                throw ex
            }
        }
    }

    fun upload(client: RemoteClient, files: List<File>, destDir: String, progress: OpProgress) {
        for (f in files) uploadOne(client, f, destDir, progress)
    }

    private fun uploadOne(client: RemoteClient, f: File, destDir: String, progress: OpProgress) {
        progress.check()
        val target = joinRemote(destDir, f.name)
        if (f.isDirectory) {
            runCatching { client.mkdir(target) } // pode já existir
            f.listFiles()?.forEach { uploadOne(client, it, target, progress) }
        } else {
            progress.label = f.name
            FileInputStream(f).use { input -> client.upload(input, target, f.length(), progress) }
        }
    }
}
