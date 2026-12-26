package com.example.filemanager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Pede a senha para criptografar (com confirmação) ou descriptografar arquivos. */
@Composable
internal fun EncryptDialog(
    decrypt: Boolean,
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (password: String, deleteOriginal: Boolean) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val transform = if (show) VisualTransformation.None else PasswordVisualTransformation()
    val valid = password.isNotEmpty() && (decrypt || password == confirm)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (decrypt) "Descriptografar $count arquivo(s)" else "Criptografar $count arquivo(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, singleLine = true,
                    label = { Text("Senha") }, visualTransformation = transform,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!decrypt) {
                    OutlinedTextField(
                        value = confirm, onValueChange = { confirm = it }, singleLine = true,
                        label = { Text("Repita a senha") }, visualTransformation = transform,
                        isError = confirm.isNotEmpty() && confirm != password,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = show, onCheckedChange = { show = it })
                    Text("Mostrar a senha")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = delete, onCheckedChange = { delete = it })
                    Text("Apagar o original depois")
                }
                Text(
                    if (decrypt) {
                        "Só arquivos .ark criados por este app. Com senha errada o arquivo não abre."
                    } else {
                        "Cria um arquivo .ark ao lado do original. Guarde a senha: sem ela não existe como recuperar o conteúdo."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(password, delete) }) {
                Text(if (decrypt) "Descriptografar" else "Criptografar")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

/** Escolhe formato, qualidade e tamanho máximo para converter imagens. */
@Composable
internal fun ConvertImagesDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (format: ImageConvert.Format, quality: Int, maxSide: Int, deleteOriginal: Boolean) -> Unit
) {
    var format by remember { mutableStateOf(ImageConvert.Format.JPEG) }
    var maxSide by remember { mutableStateOf(0) }
    var quality by remember { mutableFloatStateOf(85f) }
    var delete by remember { mutableStateOf(false) }
    val sizes = listOf(
        "Tamanho original" to 0, "Até 4096 px" to 4096, "Até 2048 px" to 2048,
        "Até 1280 px" to 1280, "Até 1024 px" to 1024, "Até 720 px" to 720
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Converter $count imagem(ns)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownField(
                    label = "Formato",
                    valueLabel = format.label,
                    options = ImageConvert.Format.entries.map { it.label to it },
                    enabled = true
                ) { format = it }
                DropdownField(
                    label = "Lado maior",
                    valueLabel = sizes.first { it.second == maxSide }.first,
                    options = sizes,
                    enabled = true
                ) { maxSide = it }
                if (format != ImageConvert.Format.PNG) {
                    Text("Qualidade: ${quality.roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                    Slider(value = quality, onValueChange = { quality = it }, valueRange = 40f..100f)
                } else {
                    Text("PNG não perde qualidade (a compressão é sem perdas).", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = delete, onCheckedChange = { delete = it })
                    Text("Apagar o original depois")
                }
                Text(
                    "As cópias ficam ao lado dos originais. Fotos giradas pelo EXIF saem na posição certa.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(format, quality.roundToInt(), maxSide, delete) }) { Text("Converter") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

/** Escolhe a conexão de rede para onde enviar os itens selecionados. */
@Composable
internal fun SendToDialog(onDismiss: () -> Unit, onPick: (Connection) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enviar para...") },
        text = {
            Column {
                ConnectionStore.items.forEach { c ->
                    TextButton(onClick = { onPick(c) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${c.name}  (${c.protocol.label})")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

/** Confirma a assinatura de APKs com a chave do app. */
@Composable
internal fun SignApkDialog(
    count: Int,
    fingerprint: String?,
    onDismiss: () -> Unit,
    onConfirm: (replaceOriginal: Boolean) -> Unit
) {
    var replace by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assinar $count APK(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Assina com uma chave criada neste aparelho (v1, v2 e v3). O APK novo fica ao lado do original, com \"-assinado\" no nome.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (fingerprint != null) "Chave do app (SHA-256):\n$fingerprint" else "A chave será criada agora, na primeira assinatura.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = replace, onCheckedChange = { replace = it })
                    Text("Substituir o original")
                }
                Text(
                    "A chave some se você desinstalar o app. APKs assinados depois disso não atualizam os anteriores.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(replace) }) { Text("Assinar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
