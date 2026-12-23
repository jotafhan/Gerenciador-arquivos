package com.example.filemanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FileOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Servidor HTTP simples para baixar arquivos do celular pelo navegador de outro aparelho
 * na mesma rede. O endereço tem um código aleatório no caminho (só quem recebe o link entra).
 * Só leitura: não aceita envio nem apaga nada.
 */
object LocalServer {
    var running by mutableStateOf(false)
        private set
    var url by mutableStateOf("")
        private set
    var roots by mutableStateOf<List<File>>(emptyList())
    var statusMessage by mutableStateOf<String?>(null)

    val bytesSent = AtomicLong()
    val requests = AtomicInteger()

    /** Envio de arquivos pelo navegador: desligado por padrão e sempre com senha. */
    var allowUpload by mutableStateOf(false)
    var uploadPin by mutableStateOf("")
    var uploadDir by mutableStateOf<File?>(null)
    val uploadedBytes = AtomicLong()
    val uploadedFiles = AtomicInteger()
    private val failures = ConcurrentHashMap<String, LongArray>() // endereço -> [erros, início da janela]

    fun randomPin(): String {
        val r = SecureRandom()
        return (1..6).map { r.nextInt(10) }.joinToString("")
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var token = ""
    @Volatile private var pool: ExecutorService? = null

    fun addRoots(files: List<File>) {
        roots = (roots + files).distinctBy { it.absolutePath }
    }

    fun removeRoot(file: File) {
        roots = roots.filter { it.absolutePath != file.absolutePath }
    }

    /** Endereço IPv4 do Wi-Fi (ou do ponto de acesso) do aparelho. */
    fun localIp(): String? {
        val candidates = ArrayList<Pair<String, String>>() // nome da interface, IP
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        for (nif in interfaces) {
            if (!runCatching { nif.isUp && !nif.isLoopback }.getOrDefault(false)) continue
            for (addr in nif.inetAddresses) {
                if (addr is Inet4Address && addr.isSiteLocalAddress) {
                    candidates.add(nif.name to (addr.hostAddress ?: continue))
                }
            }
        }
        val preferred = candidates.firstOrNull {
            it.first.startsWith("wlan") || it.first.startsWith("ap") || it.first.startsWith("swlan")
        }
        return (preferred ?: candidates.firstOrNull())?.second
    }

    fun start(context: Context): Boolean {
        if (running) return true
        if (roots.isEmpty() && !allowUpload) {
            statusMessage = "Adicione ao menos um item para compartilhar (ou ligue o envio)"
            return false
        }
        if (allowUpload && uploadPin.isBlank()) uploadPin = randomPin()
        uploadedBytes.set(0)
        uploadedFiles.set(0)
        failures.clear()
        val ip = localIp()
        if (ip == null) {
            statusMessage = "Sem rede local: conecte ao Wi-Fi ou ative o ponto de acesso"
            return false
        }
        var socket: ServerSocket? = null
        for (p in 8080..8099) {
            socket = runCatching { ServerSocket(p) }.getOrNull()
            if (socket != null) break
        }
        if (socket == null) {
            statusMessage = "Não foi possível abrir uma porta (8080 a 8099 ocupadas)"
            return false
        }
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        token = (1..12).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        serverSocket = socket
        pool = Executors.newCachedThreadPool()
        bytesSent.set(0)
        requests.set(0)
        url = "http://$ip:${socket.localPort}/$token/"
        statusMessage = null
        running = true
        val server = socket
        Thread { acceptLoop(server) }.apply { isDaemon = true; name = "ark-http" }.start()
        runCatching { ContextCompat.startForegroundService(context, Intent(context, ShareService::class.java)) }
        return true
    }

    fun stop(context: Context) {
        running = false
        url = ""
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
        runCatching { context.stopService(Intent(context, ShareService::class.java)) }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: Exception) {
                break
            }
            val p = pool
            if (p == null) {
                runCatching { client.close() }
                break
            }
            try {
                p.execute {
                    try {
                        handle(client)
                    } catch (e: Exception) {
                        // Cliente desconectou no meio: normal
                    } finally {
                        runCatching { client.close() }
                    }
                }
            } catch (e: Exception) {
                runCatching { client.close() }
            }
        }
    }

    // ------------------------------------------------------------------ HTTP

    private fun readLine(input: InputStream): String? {
        val sb = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.size() == 0) null else String(sb.toByteArray(), Charsets.UTF_8)
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.write(b)
            if (sb.size() > 8192) return null
        }
        return String(sb.toByteArray(), Charsets.UTF_8)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun human(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = -1
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024
            i++
        }
        return String.format(Locale("pt", "BR"), "%.1f %s", v, units[i])
    }

    private fun rootMap(): LinkedHashMap<String, File> {
        val map = LinkedHashMap<String, File>()
        for (f in roots) {
            var name = f.name.ifEmpty { "armazenamento" }
            var i = 2
            while (map.containsKey(name)) {
                name = "${f.name} ($i)"
                i++
            }
            map[name] = f
        }
        return map
    }

    private fun sendHeaders(out: OutputStream, status: Int, text: String, headers: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $status $text\r\n")
        headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun sendBytes(out: OutputStream, status: Int, text: String, type: String, body: ByteArray, head: Boolean) {
        sendHeaders(
            out, status, text,
            mapOf(
                "Content-Type" to type,
                "Content-Length" to body.size.toString(),
                "Cache-Control" to "no-store"
            )
        )
        if (!head) out.write(body)
        out.flush()
    }

    private fun sendText(out: OutputStream, status: Int, text: String, message: String, head: Boolean) =
        sendBytes(out, status, text, "text/plain; charset=utf-8", message.toByteArray(Charsets.UTF_8), head)

    private fun page(title: String, body: String): ByteArray = """<!doctype html>
<html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title>
<style>
:root{color-scheme:light dark;font-family:system-ui,Segoe UI,Roboto,sans-serif}
body{margin:0 auto;max-width:820px;padding:16px}
h1{font-size:20px;margin:4px 0 14px;word-break:break-all}
a{color:#0d63b5;text-decoration:none}
@media (prefers-color-scheme:dark){a{color:#8ec5ff}}
.row{display:flex;gap:10px;align-items:baseline;padding:10px 4px;border-bottom:1px solid #8884}
.row .n{flex:1;word-break:break-all}
.row .m{opacity:.65;font-size:13px;white-space:nowrap}
.bar{margin:0 0 12px;display:flex;gap:14px;flex-wrap:wrap}
</style></head><body>$body</body></html>""".toByteArray(Charsets.UTF_8)

    private fun safeName(raw: String): String {
        var n = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        n = n.map { if (it.code < 32 || it in "\\/:*?\"<>|") '_' else it }.joinToString("")
        n = n.trimStart('.')
        if (n.length > 200) {
            val ext = n.substringAfterLast('.', "")
            n = n.take(190) + if (ext.isNotEmpty() && ext.length < 10) ".$ext" else ""
        }
        return n.ifEmpty { "arquivo" }
    }

    private fun uploadPage(base: String): ByteArray {
        val script = """
var BASE = "$base";
var pin = document.getElementById('pin');
var log = document.getElementById('log');
var drop = document.getElementById('drop');
var input = document.getElementById('f');
function line(text) { var d = document.createElement('div'); d.className = 'row'; d.textContent = text; log.appendChild(d); return d; }
function send(file, next) {
  var row = line(file.name + ' — 0%');
  var x = new XMLHttpRequest();
  x.open('POST', BASE + '_upload?name=' + encodeURIComponent(file.name));
  x.setRequestHeader('X-Senha', pin.value);
  x.upload.onprogress = function (e) {
    if (e.lengthComputable) { row.textContent = file.name + ' — ' + Math.round(e.loaded * 100 / e.total) + '%'; }
  };
  x.onload = function () {
    row.textContent = file.name + (x.status == 200 ? ' — enviado ✓' : ' — falhou: ' + x.responseText);
    next();
  };
  x.onerror = function () { row.textContent = file.name + ' — erro de conexão'; next(); };
  x.send(file);
}
function sendAll(files) {
  var list = Array.prototype.slice.call(files);
  (function go() { var f = list.shift(); if (f) { send(f, go); } })();
}
input.onchange = function () { sendAll(input.files); input.value = ''; };
drop.ondragover = function (e) { e.preventDefault(); };
drop.ondrop = function (e) { e.preventDefault(); sendAll(e.dataTransfer.files); };
"""
        val body = "<h1>Enviar para o celular</h1>" +
            "<p>Digite a senha mostrada no celular e escolha os arquivos.</p>" +
            "<p><input id=\"pin\" type=\"password\" placeholder=\"Senha\" autocomplete=\"off\"></p>" +
            "<p><input id=\"f\" type=\"file\" multiple></p>" +
            "<div id=\"drop\" style=\"border:2px dashed #8886;border-radius:12px;padding:30px;text-align:center\">Ou arraste os arquivos para cá</div>" +
            "<div id=\"log\" style=\"margin-top:14px\"></div>" +
            "<p><a href=\"" + base + "\">⬅ Voltar aos arquivos</a></p>" +
            "<script>" + script + "</script>"
        return page("Enviar para o celular", body)
    }

    private fun handleUpload(
        socket: Socket,
        input: InputStream,
        out: OutputStream,
        headers: Map<String, String>,
        query: String
    ) {
        val dir = uploadDir
        if (!allowUpload || dir == null) {
            sendText(out, 403, "Forbidden", "Envio desativado", false)
            return
        }
        val client = socket.inetAddress?.hostAddress ?: "?"
        val now = System.currentTimeMillis()
        val window = 5 * 60_000L
        val previous = failures[client]
        if (previous != null && now - previous[1] < window && previous[0] >= 5) {
            sendText(out, 429, "Too Many Requests", "Muitas tentativas com senha errada. Espere alguns minutos.", false)
            return
        }
        val given = (headers["x-senha"] ?: "").toByteArray(Charsets.UTF_8)
        val expected = uploadPin.toByteArray(Charsets.UTF_8)
        if (expected.isEmpty() || !MessageDigest.isEqual(given, expected)) {
            val cur = failures[client]
            if (cur == null || now - cur[1] >= window) failures[client] = longArrayOf(1L, now) else cur[0] = cur[0] + 1
            sendText(out, 403, "Forbidden", "Senha incorreta", false)
            return
        }
        failures.remove(client)
        val len = headers["content-length"]?.toLongOrNull()
        if (len == null || len < 0) {
            sendText(out, 411, "Length Required", "Falta o tamanho do arquivo", false)
            return
        }
        val nameParam = query.split('&').firstOrNull { it.startsWith("name=") }?.substring(5) ?: ""
        val name = safeName(runCatching { URLDecoder.decode(nameParam, "UTF-8") }.getOrDefault(""))
        if (!dir.isDirectory && !dir.mkdirs()) {
            sendText(out, 500, "Internal Server Error", "Não foi possível abrir a pasta de destino", false)
            return
        }
        if (dir.usableSpace < len + (16L shl 20)) {
            sendText(out, 507, "Insufficient Storage", "Sem espaço no celular", false)
            return
        }
        if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
        val dest = FileOps.uniqueTarget(dir, name)
        val part = File(dir, ".${dest.name}.part")
        var ok = false
        try {
            FileOutputStream(part).use { fos ->
                val buf = ByteArray(256 * 1024)
                var remaining = len
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n < 0) throw EOFException("Envio interrompido")
                    fos.write(buf, 0, n)
                    remaining -= n
                    uploadedBytes.addAndGet(n.toLong())
                }
            }
            if (!part.renameTo(dest)) error("Não foi possível gravar o arquivo")
            ok = true
        } finally {
            if (!ok) part.delete()
        }
        uploadedFiles.incrementAndGet()
        sendText(out, 200, "OK", "Recebido: ${dest.name}", false)
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 30_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0]
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        requests.incrementAndGet()
        val head = method == "HEAD"
        if (method != "GET" && !head && method != "POST") {
            sendText(out, 405, "Method Not Allowed", "Método não permitido", false)
            return
        }
        val target = parts[1]
        val q = target.indexOf('?')
        val rawPath = if (q >= 0) target.substring(0, q) else target
        val query = if (q >= 0) target.substring(q + 1) else ""
        val path = runCatching { URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8") }.getOrNull()
        if (path == null) {
            sendText(out, 400, "Bad Request", "Endereço inválido", head)
            return
        }
        val segs = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (segs.isEmpty() || segs[0] != token || segs.any { it == ".." || it == "." }) {
            sendText(out, 404, "Not Found", "Link inválido ou expirado", head)
            return
        }
        val rest = segs.drop(1)
        val base = "/$token/"
        val map = rootMap()

        // Envio pelo navegador (página e recebimento)
        if (rest.size == 1 && rest[0] == "_enviar" && method == "GET") {
            if (!allowUpload || uploadDir == null) {
                sendText(out, 404, "Not Found", "Envio desativado", head)
            } else {
                sendBytes(out, 200, "OK", "text/html; charset=utf-8", uploadPage(base), head)
            }
            return
        }
        if (rest.size == 1 && rest[0] == "_upload" && method == "POST") {
            handleUpload(socket, input, out, headers, query)
            return
        }
        if (method == "POST") {
            sendText(out, 405, "Method Not Allowed", "Método não permitido", false)
            return
        }

        // Página inicial: itens compartilhados
        if (rest.isEmpty()) {
            val rows = StringBuilder()
            if (allowUpload && uploadDir != null) {
                rows.append("<div class=\"bar\"><a href=\"").append(base).append("_enviar\">⬆ Enviar arquivos para o celular</a></div>")
            }
            for ((name, f) in map) {
                val dir = f.isDirectory
                rows.append("<div class=\"row\"><a class=\"n\" href=\"").append(base).append(enc(name))
                    .append(if (dir) "/" else "").append("\">").append(if (dir) "📁 " else "📄 ")
                    .append(esc(name)).append("</a><span class=\"m\">")
                    .append(if (dir) "pasta" else human(f.length())).append("</span></div>")
            }
            sendBytes(out, 200, "OK", "text/html; charset=utf-8", page("Ark Gerenciador", "<h1>Ark Gerenciador</h1>$rows"), head)
            return
        }

        val root = map[rest[0]]
        if (root == null) {
            sendText(out, 404, "Not Found", "Item não encontrado", head)
            return
        }
        var file: File = root
        for (s in rest.drop(1)) file = File(file, s)
        val rootCanon = runCatching { root.canonicalPath }.getOrNull()
        val fileCanon = runCatching { file.canonicalPath }.getOrNull()
        val inside = rootCanon != null && fileCanon != null &&
            (fileCanon == rootCanon || fileCanon.startsWith(rootCanon + File.separator))
        if (!inside || !file.exists()) {
            sendText(out, 404, "Not Found", "Item não encontrado", head)
            return
        }
        if (file.isDirectory) {
            if (query.contains("zip=1")) {
                sendZip(out, file, head)
            } else {
                sendListing(out, file, rest, base, head)
            }
        } else {
            sendFile(out, file, headers, head)
        }
    }

    private fun sendListing(out: OutputStream, dir: File, rest: List<String>, base: String, head: Boolean) {
        val here = base + rest.joinToString("/") { enc(it) } + "/"
        val children = (dir.listFiles() ?: emptyArray())
            .filter { !it.name.startsWith(".") }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
        val sb = StringBuilder()
        sb.append("<h1>").append(esc("/" + rest.joinToString("/"))).append("</h1>")
        sb.append("<div class=\"bar\"><a href=\"").append(if (rest.size > 1) here + "../" else base)
            .append("\">⬆ Voltar</a><a href=\"").append(here).append("?zip=1\">⬇ Baixar a pasta em ZIP</a></div>")
        for (c in children) {
            val d = c.isDirectory
            sb.append("<div class=\"row\"><a class=\"n\" href=\"").append(here).append(enc(c.name))
                .append(if (d) "/" else "").append("\">").append(if (d) "📁 " else "")
                .append(esc(c.name)).append("</a><span class=\"m\">")
                .append(if (d) "" else human(c.length()) + " • ").append(fmt.format(Date(c.lastModified())))
                .append("</span></div>")
        }
        if (children.isEmpty()) sb.append("<p>Pasta vazia</p>")
        sendBytes(out, 200, "OK", "text/html; charset=utf-8", page(dir.name, sb.toString()), head)
    }

    private fun mimeOf(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"

    private fun sendFile(out: OutputStream, file: File, headers: Map<String, String>, head: Boolean) {
        val len = file.length()
        var start = 0L
        var end = len - 1
        var status = 200
        val range = headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.substring(6).substringBefore(',').trim()
            val a = spec.substringBefore('-')
            val b = spec.substringAfter('-', "")
            try {
                if (a.isEmpty()) {
                    start = (len - b.toLong()).coerceAtLeast(0L)
                } else {
                    start = a.toLong()
                    if (b.isNotEmpty()) end = minOf(b.toLong(), len - 1)
                }
                if (start > end || start >= len) {
                    sendHeaders(out, 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$len", "Content-Length" to "0"))
                    out.flush()
                    return
                }
                status = 206
            } catch (e: NumberFormatException) {
                start = 0L
                end = len - 1
            }
        }
        val h = linkedMapOf(
            "Content-Type" to mimeOf(file),
            "Content-Length" to (end - start + 1).coerceAtLeast(0L).toString(),
            "Accept-Ranges" to "bytes"
        )
        if (status == 206) h["Content-Range"] = "bytes $start-$end/$len"
        sendHeaders(out, status, if (status == 206) "Partial Content" else "OK", h)
        if (head || len == 0L) {
            out.flush()
            return
        }
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            var remaining = end - start + 1
            val buf = ByteArray(256 * 1024)
            while (remaining > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
                bytesSent.addAndGet(n.toLong())
            }
        }
        out.flush()
    }

    private class CountingOut(private val target: OutputStream) : OutputStream() {
        override fun write(b: Int) {
            target.write(b)
            bytesSent.addAndGet(1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            bytesSent.addAndGet(len.toLong())
        }

        override fun flush() = target.flush()
        override fun close() {} // não fecha o socket
    }

    /** Envia a pasta como ZIP, montando enquanto transmite (sem arquivo temporário). */
    private fun sendZip(out: OutputStream, dir: File, head: Boolean) {
        val name = dir.name.ifEmpty { "pasta" }
        val ascii = name.map { if (it.code in 32..126 && it != '"') it else '_' }.joinToString("")
        sendHeaders(
            out, 200, "OK",
            mapOf(
                "Content-Type" to "application/zip",
                "Content-Disposition" to "attachment; filename=\"$ascii.zip\"; filename*=UTF-8''${enc("$name.zip")}"
            )
        )
        if (head) {
            out.flush()
            return
        }
        val zos = ZipOutputStream(CountingOut(out))
        zos.setLevel(Deflater.BEST_SPEED)
        val buf = ByteArray(256 * 1024)
        for (f in dir.walkTopDown().onEnter { !it.name.startsWith(".") || it == dir }) {
            if (!f.isFile || f.name.startsWith(".")) continue
            val entryName = f.relativeTo(dir).path.replace(File.separatorChar, '/')
            zos.putNextEntry(ZipEntry(entryName))
            f.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    zos.write(buf, 0, n)
                }
            }
            zos.closeEntry()
        }
        zos.finish()
        out.flush()
    }
}

/** Mantém o servidor vivo com o app em segundo plano e mostra o endereço na notificação. */
class ShareService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Servidor local", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LocalServer.stop(this)
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        if (wifiLock == null) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ark-share")
                lock.setReferenceCounted(false)
                lock.acquire()
                wifiLock = lock
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { wifiLock?.release() }
        wifiLock = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
        val open = PendingIntent.getActivity(
            this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, ShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Servidor local ativo")
            .setContentText(LocalServer.url)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Parar", stop)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.example.filemanager.STOP_SHARE"
        private const val CHANNEL = "share_server"
        private const val NOTIFICATION_ID = 1003
    }
}
