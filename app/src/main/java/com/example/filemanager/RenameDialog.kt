package com.example.filemanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * Renomear (um ou vários itens): campo com a parte escolhida (nome, nome completo, extensão ou
 * regex), configurações avançadas (maiúsculas, remover caracteres, número incremental) e uma
 * prévia do resultado.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RenameDialog(files: List<File>, onDismiss: () -> Unit, onConfirm: (RenameOptions) -> Unit) {
    val context = LocalContext.current
    val single = files.size == 1
    val history = remember { RenameHistory.load(context) }

    fun prefill(m: RenameMode): String = when (m) {
        RenameMode.NAME -> if (single) files[0].nameWithoutExtension else ""
        RenameMode.FULL -> if (single) files[0].name else ""
        RenameMode.EXT -> files.firstOrNull { it.isFile }?.extension.orEmpty()
        RenameMode.REGEX -> ""
    }

    var mode by remember { mutableStateOf(if (single) RenameMode.FULL else RenameMode.NAME) }
    var text by remember { mutableStateOf(prefill(mode)) }
    var advanced by remember { mutableStateOf(true) }
    var upper by remember { mutableStateOf(false) }
    var lower by remember { mutableStateOf(false) }
    var capitalize by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf("") }
    var numberFormat by remember { mutableStateOf("(%01d)") }
    var start by remember { mutableStateOf("1") }
    var prefix by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }

    val options = RenameOptions(
        mode = mode, text = text, upper = upper, lower = lower, capitalize = capitalize,
        remove = remove, numberFormat = numberFormat, start = start.toIntOrNull() ?: 1, prefix = prefix
    )
    val preview = RenameTools.preview(files, options, 3)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Renomear", modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { AppIcon("✕") }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text(mode.label) },
                        trailingIcon = {
                            if (history.isNotEmpty()) {
                                IconButton(onClick = { historyOpen = true }) { AppIcon("▾") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(expanded = historyOpen, onDismissRequest = { historyOpen = false }) {
                        history.forEach { h ->
                            DropdownMenuItem(text = { Text(h) }, onClick = { text = h; historyOpen = false })
                        }
                    }
                }
                if (mode == RenameMode.REGEX) {
                    Text(
                        "Escreva padrão/substituição, por exemplo: (\\d+)/Foto_\$1",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    RenameMode.entries.forEach { m ->
                        Row(
                            modifier = Modifier.clickable { mode = m; text = prefill(m) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = mode == m, onClick = { mode = m; text = prefill(m) })
                            Text(m.label, modifier = Modifier.padding(end = 8.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { advanced = !advanced },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon(if (advanced) "▴" else "▾")
                    Text(
                        "Configurações avançadas",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                if (advanced) {
                    CheckLine("MAIÚSCULAS", upper) { upper = it; if (it) { lower = false; capitalize = false } }
                    CheckLine("minúsculas", lower) { lower = it; if (it) { upper = false; capitalize = false } }
                    CheckLine("Capitalizar", capitalize) { capitalize = it; if (it) { upper = false; lower = false } }
                    OutlinedTextField(
                        value = remove, onValueChange = { remove = it }, singleLine = true,
                        label = { Text("Remover caracteres") }, modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = numberFormat, onValueChange = { numberFormat = it }, singleLine = true,
                            label = { Text("Formato de número incremental") }, modifier = Modifier.weight(2f)
                        )
                        OutlinedTextField(
                            value = start, onValueChange = { start = it.filter(Char::isDigit).take(9) }, singleLine = true,
                            label = { Text("Número inicial") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    CheckLine("Prefixo", prefix) { prefix = it }
                    Text(
                        "O número só é usado em Nome e Nome completo, com mais de um item.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (preview.isEmpty()) {
                    Text("Nenhuma mudança com estas opções", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Prévia (${files.size} item(ns)):", style = MaterialTheme.typography.labelMedium)
                    preview.forEach { (old, new) ->
                        Text("$old\n→ $new", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = preview.isNotEmpty(),
                onClick = {
                    RenameHistory.add(context, text)
                    onConfirm(options)
                }
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCELAR") } }
    )
}

@Composable
private fun CheckLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}
