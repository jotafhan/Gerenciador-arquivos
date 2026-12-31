package com.example.filemanager

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

/** Opções da sincronização: pasta do celular, direção e o que fazer com as diferenças. */
@Composable
internal fun SyncOptionsDialog(
    remotePath: String,
    storage: File,
    onDismiss: () -> Unit,
    onAnalyze: (SyncOptions) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var folder by remember {
        mutableStateOf(
            prefs.getString("sync_folder", null)?.let { File(it) }?.takeIf { it.isDirectory }
                ?: File(storage, "Download")
        )
    }
    var upload by remember { mutableStateOf(true) }
    var recursive by remember { mutableStateOf(true) }
    var mirror by remember { mutableStateOf(false) }
    var useDate by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sincronizar pasta") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Servidor: $remotePath", style = MaterialTheme.typography.bodyMedium)
                Text("Celular: ${folder.absolutePath}", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { picking = true }) { Text("Escolher a pasta do celular") }
                Row(
                    modifier = Modifier.clickable { upload = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = upload, onClick = { upload = true })
                    Text("Enviar: celular → servidor")
                }
                Row(
                    modifier = Modifier.clickable { upload = false },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = !upload, onClick = { upload = false })
                    Text("Baixar: servidor → celular")
                }
                SyncCheck("Incluir subpastas", recursive) { recursive = it }
                SyncCheck("Espelhar: apagar no destino o que não existe na origem", mirror) { mirror = it }
                SyncCheck("Copiar também quando a origem é mais nova (pela data)", useDate) { useDate = it }
                Text(
                    "Por padrão só copia o que falta ou tem tamanho diferente. A data pode falhar em servidores FTP (fuso horário). " +
                        "Nada é copiado ou apagado antes de você ver o resumo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit().putString("sync_folder", folder.absolutePath).apply()
                onAnalyze(SyncOptions(folder, upload, recursive, mirror, useDate))
            }) { Text("Analisar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
    if (picking) {
        FolderPickerDialog(
            title = "Pasta do celular",
            root = storage,
            start = folder,
            confirmLabel = "Usar esta pasta",
            onDismiss = { picking = false },
            onPick = { folder = it; picking = false }
        )
    }
}

@Composable
private fun SyncCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Resumo do que a sincronização vai fazer; só executa depois do "Sincronizar". */
@Composable
internal fun SyncReviewDialog(plan: SyncPlan, onDismiss: () -> Unit, onRun: () -> Unit) {
    val context = LocalContext.current
    val nothing = plan.copies.isEmpty() && plan.deletes.isEmpty()
    val destination = if (plan.options.upload) "no servidor" else "no celular"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Resumo da sincronização") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(if (plan.options.upload) "Celular → servidor" else "Servidor → celular", style = MaterialTheme.typography.titleSmall)
                if (nothing) {
                    Text("Tudo já está igual (${plan.same} arquivo(s)).")
                } else {
                    Text("Copiar: ${plan.copies.size} arquivo(s), ${Formatter.formatFileSize(context, plan.bytes)}")
                    plan.copies.take(5).forEach { Text("• ${it.rel}", style = MaterialTheme.typography.bodySmall) }
                    if (plan.copies.size > 5) Text("e mais ${plan.copies.size - 5}", style = MaterialTheme.typography.bodySmall)
                    Text("Já iguais: ${plan.same}")
                    if (plan.deletes.isNotEmpty()) {
                        Text(
                            "Apagar $destination: ${plan.deletes.size} item(ns)",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleSmall
                        )
                        plan.deletes.take(5).forEach { Text("• ${it.rel}", style = MaterialTheme.typography.bodySmall) }
                        if (plan.deletes.size > 5) Text("e mais ${plan.deletes.size - 5}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (plan.options.upload) "O servidor não tem lixeira: estes itens não voltam."
                            else "Os itens apagados no celular vão para a lixeira do app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !nothing, onClick = onRun) { Text("Sincronizar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (nothing) "Fechar" else "Cancelar") } }
    )
}
