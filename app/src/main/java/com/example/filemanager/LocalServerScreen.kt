package com.example.filemanager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import java.io.File

private fun makeQr(text: String): ImageBitmap? = runCatching {
    val size = 512
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        for (x in 0 until size) {
            pixels[y * size + x] = if (matrix.get(x, y)) AColor.BLACK else AColor.WHITE
        }
    }
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bmp.setPixels(pixels, 0, size, 0, 0, size, size)
    bmp.asImageBitmap()
}.getOrNull()

/** Tela "Compartilhar por link local": liga o servidor HTTP e mostra o endereço e o QR code. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalServerScreen(storage: File, onClose: () -> Unit) {
    val context = LocalContext.current
    var pickFolder by remember { mutableStateOf(false) }
    var pickUploadDir by remember { mutableStateOf(false) }
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    LaunchedEffect(Unit) {
        if (LocalServer.uploadDir == null) {
            LocalServer.uploadDir = prefs.getString("share_upload_dir", null)?.let { File(it) }?.takeIf { it.isDirectory }
                ?: File(storage, "Download")
        }
    }
    var tick by remember { mutableIntStateOf(0) }
    val running = LocalServer.running

    LaunchedEffect(running) {
        while (running) {
            delay(1000)
            tick++
        }
    }
    BackHandler { onClose() }

    val url = LocalServer.url
    val qr = remember(url) { if (url.isEmpty()) null else makeQr(url) }
    val stats = remember(tick, running) {
        "${LocalServer.requests.get()} pedido(s)  •  ${Formatter.formatFileSize(context, LocalServer.bytesSent.get())} baixados" +
            if (LocalServer.allowUpload) {
                "  •  ${LocalServer.uploadedFiles.get()} arquivo(s) recebido(s) (${Formatter.formatFileSize(context, LocalServer.uploadedBytes.get())})"
            } else {
                ""
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Link local") },
                navigationIcon = { TextButton(onClick = onClose) { AppIcon("←") } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                if (running) "Servidor ativo" else "Servidor parado",
                style = MaterialTheme.typography.titleMedium
            )
            if (running) {
                Text(url, style = MaterialTheme.typography.bodyLarge)
                qr?.let {
                    Image(
                        bitmap = it,
                        contentDescription = "QR code do link",
                        modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("link", url))
                        Toast.makeText(context, "Link copiado", Toast.LENGTH_SHORT).show()
                    }) { Text("Copiar link") }
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                        context.startActivity(Intent.createChooser(send, "Enviar link").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Enviar link") }
                }
                Text(stats, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Abra o endereço (ou leia o QR code) no navegador de outro aparelho ligado na mesma rede Wi-Fi.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            LocalServer.statusMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = { if (running) LocalServer.stop(context) else LocalServer.start(context) }
            ) { Text(if (running) "Parar servidor" else "Iniciar servidor") }

            HorizontalDivider()
            Text("Itens compartilhados", style = MaterialTheme.typography.titleMedium)
            if (LocalServer.roots.isEmpty()) {
                Text(
                    "Nada ainda. Adicione uma pasta aqui, ou selecione arquivos no navegador e use ⋮ > Compartilhar link local.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            LocalServer.roots.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(if (f.isDirectory) "📁" else iconFor(f))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name.ifEmpty { f.absolutePath }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            f.absolutePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = { LocalServer.removeRoot(f) }) { AppIcon("✕") }
                }
            }
            OutlinedButton(onClick = { pickFolder = true }) { Text("＋ Adicionar pasta") }

            HorizontalDivider()
            Text("Receber arquivos", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val on = !LocalServer.allowUpload
                        LocalServer.allowUpload = on
                        if (on && LocalServer.uploadPin.isBlank()) LocalServer.uploadPin = LocalServer.randomPin()
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Permitir envio pelo navegador")
                    Text(
                        "O outro aparelho abre a página de envio, digita a senha e manda arquivos para o celular",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = LocalServer.allowUpload, onCheckedChange = null)
            }
            if (LocalServer.allowUpload) {
                OutlinedTextField(
                    value = LocalServer.uploadPin,
                    onValueChange = { v -> LocalServer.uploadPin = v.filter { it.isLetterOrDigit() }.take(12) },
                    label = { Text("Senha de envio") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = { LocalServer.uploadPin = LocalServer.randomPin() }) { Text("Gerar outra senha") }
                Text(
                    "Os arquivos recebidos vão para:\n${LocalServer.uploadDir?.absolutePath ?: "—"}",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { pickUploadDir = true }) { Text("Escolher pasta de destino") }
                if (running) {
                    Text("Página de envio:\n${url}_enviar", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("link de envio", url + "_enviar"))
                        Toast.makeText(context, "Link de envio copiado", Toast.LENGTH_SHORT).show()
                    }) { Text("Copiar link de envio") }
                }
            }
            Text(
                "Quem tiver o link consegue baixar os itens acima enquanto o servidor estiver ativo. " +
                    "O link muda a cada vez que o servidor é iniciado. Use só em redes em que você confia. " +
                    if (LocalServer.allowUpload) {
                        "Com o envio ligado, quem tiver o link e a senha também grava arquivos no celular " +
                            "(arquivos de mesmo nome não são sobrescritos); a senha e os arquivos viajam sem criptografia (http)."
                    } else {
                        "Com o envio desligado, nada pode ser enviado ou apagado por ele."
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (pickUploadDir) {
        FolderPickerDialog(
            title = "Pasta que recebe os arquivos",
            root = storage,
            start = LocalServer.uploadDir ?: storage,
            confirmLabel = "Receber aqui",
            onDismiss = { pickUploadDir = false },
            onPick = {
                LocalServer.uploadDir = it
                prefs.edit().putString("share_upload_dir", it.absolutePath).apply()
                pickUploadDir = false
            }
        )
    }
    if (pickFolder) {
        FolderPickerDialog(
            title = "Compartilhar pasta",
            root = storage,
            start = storage,
            confirmLabel = "Compartilhar",
            onDismiss = { pickFolder = false },
            onPick = {
                LocalServer.addRoots(listOf(it))
                pickFolder = false
            }
        )
    }
}
