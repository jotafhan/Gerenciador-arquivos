package com.example.filemanager

import android.net.Uri
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Properties
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long
)

/** Um servidor remoto. Cada operação abre o seu próprio cliente e o fecha no fim (use { }). */
interface RemoteClient : AutoCloseable {
    val rootPath: String
    fun list(path: String): List<RemoteEntry>
    fun download(path: String, out: OutputStream, progress: OpProgress?)
    fun upload(input: InputStream, path: String, size: Long, progress: OpProgress?)
    fun mkdir(path: String)
    fun delete(entry: RemoteEntry)
    fun rename(entry: RemoteEntry, newPath: String)
}

object RemoteClients {
    fun open(c: Connection): RemoteClient = when (c.protocol) {
        Protocol.FTP -> FtpRemote(c)
        Protocol.SFTP -> SftpRemote(c)
        Protocol.SMB -> SmbRemote(c)
        Protocol.WEBDAV -> WebDavRemote(c)
    }
}

internal fun joinRemote(dir: String, name: String): String =
    if (dir.endsWith("/")) dir + name else "$dir/$name"

internal fun parentRemote(path: String): String {
    val t = path.trimEnd('/')
    val i = t.lastIndexOf('/')
    return if (i <= 0) "/" else t.substring(0, i)
}

/** Copia [input] para [output] contando o progresso e respeitando o cancelamento. */
internal fun pump(input: InputStream, output: OutputStream, progress: OpProgress?) {
    val buf = ByteArray(256 * 1024)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        output.write(buf, 0, n)
        if (progress != null) {
            progress.check()
            progress.done += n
        }
    }
    output.flush()
}

/** Conta os bytes que passam (para bibliotecas que copiam sozinhas, como o JSch). */
internal class ProgressOutputStream(
    private val target: OutputStream,
    private val progress: OpProgress?
) : OutputStream() {
    override fun write(b: Int) {
        target.write(b)
        progress?.let { it.check(); it.done += 1 }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        target.write(b, off, len)
        progress?.let { it.check(); it.done += len }
    }

    override fun flush() = target.flush()
    override fun close() = target.close()
}

internal class ProgressInputStream(
    private val source: InputStream,
    private val progress: OpProgress?
) : InputStream() {
    override fun read(): Int {
        val r = source.read()
        if (r >= 0) progress?.let { it.check(); it.done += 1 }
        return r
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = source.read(b, off, len)
        if (n > 0) progress?.let { it.check(); it.done += n }
        return n
    }

    override fun close() = source.close()
}

// ------------------------------------------------------------------ FTP / FTPS

class FtpRemote(c: Connection) : RemoteClient {
    private val client: FTPClient = if (c.secure) FTPSClient() else FTPClient()
    override val rootPath = "/"

    init {
        client.controlEncoding = "UTF-8"
        client.connectTimeout = 15000
        client.connect(c.host, c.port)
        val ok = if (c.user.isBlank()) client.login("anonymous", "anonymous@") else client.login(c.user, c.password)
        if (!ok) {
            runCatching { client.disconnect() }
            throw IllegalStateException("Usuário ou senha incorretos")
        }
        val secure = client as? FTPSClient
        secure?.execPBSZ(0)
        secure?.execPROT("P")
        client.enterLocalPassiveMode()
        client.setFileType(FTP.BINARY_FILE_TYPE)
    }

    override fun list(path: String): List<RemoteEntry> =
        client.listFiles(path)
            .filter { it.name != "." && it.name != ".." }
            .map { f ->
                RemoteEntry(
                    f.name,
                    joinRemote(path, f.name),
                    f.isDirectory,
                    f.size,
                    f.timestamp?.timeInMillis ?: 0L
                )
            }

    override fun download(path: String, out: OutputStream, progress: OpProgress?) {
        val stream = client.retrieveFileStream(path) ?: error("Não foi possível abrir o arquivo")
        stream.use { pump(it, out, progress) }
        if (!client.completePendingCommand()) error("Falha ao terminar o download")
    }

    override fun upload(input: InputStream, path: String, size: Long, progress: OpProgress?) {
        val stream = client.storeFileStream(path) ?: error("O servidor recusou o envio")
        stream.use { pump(input, it, progress) }
        if (!client.completePendingCommand()) error("Falha ao terminar o envio")
    }

    override fun mkdir(path: String) {
        if (!client.makeDirectory(path)) error("Não foi possível criar a pasta")
    }

    override fun delete(entry: RemoteEntry) {
        if (entry.isDir) {
            for (child in list(entry.path)) delete(child)
            if (!client.removeDirectory(entry.path)) error("Não foi possível apagar a pasta ${entry.name}")
        } else if (!client.deleteFile(entry.path)) {
            error("Não foi possível apagar ${entry.name}")
        }
    }

    override fun rename(entry: RemoteEntry, newPath: String) {
        if (!client.rename(entry.path, newPath)) error("Não foi possível renomear")
    }

    override fun close() {
        runCatching { client.logout() }
        runCatching { client.disconnect() }
    }
}

// ------------------------------------------------------------------ SFTP (SSH)

class SftpRemote(c: Connection) : RemoteClient {
    private val session: Session
    private val channel: ChannelSftp
    override val rootPath: String

    init {
        val jsch = JSch()
        session = jsch.getSession(c.user, c.host, c.port)
        session.setPassword(c.password)
        // Sem verificação da chave do servidor (limite conhecido, ver README)
        session.setConfig("StrictHostKeyChecking", "no")
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        session.timeout = 30000
        session.connect(15000)
        channel = session.openChannel("sftp") as ChannelSftp
        channel.connect(15000)
        rootPath = runCatching { channel.pwd() }.getOrDefault("/")
    }

    override fun list(path: String): List<RemoteEntry> =
        channel.ls(path)
            .filterIsInstance<ChannelSftp.LsEntry>()
            .filter { it.filename != "." && it.filename != ".." }
            .map { e ->
                RemoteEntry(
                    e.filename,
                    joinRemote(path, e.filename),
                    e.attrs.isDir,
                    e.attrs.getSize(),
                    e.attrs.getMTime() * 1000L
                )
            }

    override fun download(path: String, out: OutputStream, progress: OpProgress?) {
        try {
            channel.get(path, ProgressOutputStream(out, progress))
        } catch (e: Exception) {
            if (progress?.cancelled == true) throw OperationCancelledException()
            throw e
        }
    }

    override fun upload(input: InputStream, path: String, size: Long, progress: OpProgress?) {
        try {
            channel.put(ProgressInputStream(input, progress), path)
        } catch (e: Exception) {
            if (progress?.cancelled == true) throw OperationCancelledException()
            throw e
        }
    }

    override fun mkdir(path: String) = channel.mkdir(path)

    override fun delete(entry: RemoteEntry) {
        if (entry.isDir) {
            for (child in list(entry.path)) delete(child)
            channel.rmdir(entry.path)
        } else {
            channel.rm(entry.path)
        }
    }

    override fun rename(entry: RemoteEntry, newPath: String) = channel.rename(entry.path, newPath)

    override fun close() {
        runCatching { channel.disconnect() }
        runCatching { session.disconnect() }
    }
}

// ------------------------------------------------------------------ SMB (Windows / Samba)

/**
 * Com o campo "compartilhamento" vazio, a raiz "/" lista os compartilhamentos do servidor
 * e os caminhos começam pelo nome do compartilhamento. Com ele preenchido, os caminhos
 * são relativos a esse compartilhamento.
 */
class SmbRemote(private val c: Connection) : RemoteClient {
    private val ctx: CIFSContext
    override val rootPath = "/"

    init {
        val props = Properties()
        props.setProperty("jcifs.smb.client.minVersion", "SMB202")
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311")
        props.setProperty("jcifs.smb.client.connTimeout", "15000")
        props.setProperty("jcifs.smb.client.responseTimeout", "30000")
        val base = BaseContext(PropertyConfiguration(props))
        ctx = if (c.user.isBlank()) {
            base.withAnonymousCredentials()
        } else {
            base.withCredentials(NtlmPasswordAuthenticator(c.domain, c.user, c.password))
        }
    }

    private fun url(path: String, dir: Boolean): String {
        val rest = path.trim('/')
        val server = "smb://${c.host}${if (c.port != 445) ":${c.port}" else ""}/"
        val full = if (c.share.isBlank()) {
            rest
        } else {
            c.share.trim('/') + if (rest.isEmpty()) "" else "/$rest"
        }
        return server + full + (if (dir && full.isNotEmpty()) "/" else "")
    }

    private fun file(path: String, dir: Boolean = false) = SmbFile(url(path, dir), ctx)

    override fun list(path: String): List<RemoteEntry> =
        file(path, true).listFiles().map { f ->
            val isDir = f.isDirectory
            val name = f.name.trimEnd('/')
            RemoteEntry(name, joinRemote(path, name), isDir, if (isDir) 0L else f.length(), f.lastModified())
        }

    override fun download(path: String, out: OutputStream, progress: OpProgress?) {
        file(path).inputStream.use { pump(it, out, progress) }
    }

    override fun upload(input: InputStream, path: String, size: Long, progress: OpProgress?) {
        file(path).outputStream.use { pump(input, it, progress) }
    }

    override fun mkdir(path: String) = file(path, true).mkdir()

    override fun delete(entry: RemoteEntry) = file(entry.path, entry.isDir).delete()

    override fun rename(entry: RemoteEntry, newPath: String) =
        file(entry.path, entry.isDir).renameTo(file(newPath, entry.isDir))

    override fun close() {
        runCatching { ctx.close() }
    }
}

// ------------------------------------------------------------------ WebDAV

class WebDavRemote(private val c: Connection) : RemoteClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val base = c.host.trim().trimEnd('/')
    private val auth: String? = if (c.user.isBlank()) null else Credentials.basic(c.user, c.password)
    override val rootPath = "/"

    private fun url(path: String, dir: Boolean = false): String {
        val enc = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }
        return if (enc.isEmpty()) "$base/" else "$base/$enc" + if (dir) "/" else ""
    }

    private fun request(
        url: String,
        method: String,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap()
    ): Request {
        val b = Request.Builder().url(url).method(method, body)
        auth?.let { b.header("Authorization", it) }
        headers.forEach { (k, v) -> b.header(k, v) }
        return b.build()
    }

    private fun check(code: Int, ok: Boolean) {
        if (!ok) {
            error(
                when (code) {
                    401 -> "Usuário ou senha incorretos"
                    403 -> "Acesso negado"
                    404 -> "Não encontrado no servidor"
                    else -> "O servidor respondeu $code"
                }
            )
        }
    }

    override fun list(path: String): List<RemoteEntry> {
        val xml = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/></d:prop></d:propfind>"""
        val body = xml.toRequestBody("application/xml".toMediaType())
        http.newCall(request(url(path, true), "PROPFIND", body, mapOf("Depth" to "1"))).execute().use { resp ->
            check(resp.code, resp.code == 207 || resp.isSuccessful)
            return parse(resp.body?.string().orEmpty(), path)
        }
    }

    private fun textOf(parent: Element, tag: String): String? =
        (parent.getElementsByTagNameNS("DAV:", tag).item(0) as? Element)?.textContent

    private fun parse(xml: String, dir: String): List<RemoteEntry> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val selfPath = runCatching { URI(url(dir, true)).path.trimEnd('/') }.getOrDefault("")
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        val out = ArrayList<RemoteEntry>()
        for (i in 0 until responses.length) {
            val r = responses.item(i) as? Element ?: continue
            val href = textOf(r, "href")?.trim() ?: continue
            val hrefPath = (runCatching { URI(href).path }.getOrNull() ?: href).trimEnd('/')
            if (hrefPath == selfPath) continue
            val name = hrefPath.substringAfterLast('/')
            if (name.isEmpty()) continue
            val isDir = r.getElementsByTagNameNS("DAV:", "collection").length > 0
            val size = textOf(r, "getcontentlength")?.trim()?.toLongOrNull() ?: 0L
            val modified = textOf(r, "getlastmodified")?.let {
                runCatching { format.parse(it.trim())?.time }.getOrNull()
            } ?: 0L
            out.add(RemoteEntry(name, joinRemote(dir, name), isDir, if (isDir) 0L else size, modified))
        }
        return out
    }

    override fun download(path: String, out: OutputStream, progress: OpProgress?) {
        http.newCall(request(url(path), "GET")).execute().use { resp ->
            check(resp.code, resp.isSuccessful)
            val stream = resp.body?.byteStream() ?: error("Resposta vazia")
            stream.use { pump(it, out, progress) }
        }
    }

    override fun upload(input: InputStream, path: String, size: Long, progress: OpProgress?) {
        val counted = ProgressInputStream(input, progress)
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                counted.source().use { sink.writeAll(it) }
            }
        }
        try {
            http.newCall(request(url(path), "PUT", body)).execute().use { resp ->
                check(resp.code, resp.isSuccessful)
            }
        } catch (e: Exception) {
            if (progress?.cancelled == true) throw OperationCancelledException()
            throw e
        }
    }

    override fun mkdir(path: String) {
        http.newCall(request(url(path, true), "MKCOL")).execute().use { resp ->
            check(resp.code, resp.isSuccessful)
        }
    }

    override fun delete(entry: RemoteEntry) {
        http.newCall(request(url(entry.path, entry.isDir), "DELETE")).execute().use { resp ->
            check(resp.code, resp.isSuccessful)
        }
    }

    override fun rename(entry: RemoteEntry, newPath: String) {
        val headers = mapOf("Destination" to url(newPath, entry.isDir), "Overwrite" to "F")
        http.newCall(request(url(entry.path, entry.isDir), "MOVE", null, headers)).execute().use { resp ->
            check(resp.code, resp.isSuccessful)
        }
    }

    override fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}
