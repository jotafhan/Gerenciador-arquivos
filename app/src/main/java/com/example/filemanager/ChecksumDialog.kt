package com.example.filemanager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Mostra CRC32, MD5, SHA-1 e SHA-256 dos arquivos; toque num valor para copiar, ou cole um para comparar. */
@Composable
internal fun ChecksumDialog(files: List<File>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var results by remember { mutableStateOf<List<FileHashes>>(emptyList()) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var doneBytes by remember { mutableLongStateOf(0L) }
    var finished by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf("") }
    val totalBytes = remember { files.sumOf { it.length() }.coerceAtLeast(1L) }

    LaunchedEffect(files) {
        withContext(Dispatchers.IO) {
            val acc = ArrayList<FileHashes>()
            val err = ArrayList<String>()
            var before = 0L
            for (f in files) {
                ensureActive()
                var current = 0L
                try {
                    acc.add(Hashing.compute(f) { n ->
                        current += n
                        doneBytes = before + current
                    })
                } catch (e: java.io.IOException) {
                    err.add("${f.name}: ${e.message ?: "não consegui ler"}")
                }
                before += f.length()
                doneBytes = before
                results = acc.toList()
                errors = err.toList()
            }
            finished = true
        }
    }

    fun copy(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("checksum", text))
        Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show()
    }

    val query = compare.trim().lowercase()
    fun hit(value: String) = query.isNotEmpty() && value == query
    val anyHit = results.any { hit(it.crc32) || hit(it.md5) || hit(it.sha1) || hit(it.sha256) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Checksums") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!finished) {
                    LinearProgressIndicator(
                        progress = { (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                results.forEach { h ->
                    Text(h.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        Formatter.formatFileSize(context, h.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    listOf("CRC32" to h.crc32, "MD5" to h.md5, "SHA-1" to h.sha1, "SHA-256" to h.sha256).forEach { (label, value) ->
                        val match = hit(value)
                        Text(
                            "$label: $value" + if (match) "   ✓ confere" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (match) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.clickable { copy(value) }
                        )
                    }
                }
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (finished && results.isNotEmpty()) {
                    OutlinedTextField(
                        value = compare,
                        onValueChange = { compare = it },
                        singleLine = true,
                        label = { Text("Comparar com (cole um valor)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (query.isNotEmpty()) {
                        Text(
                            if (anyHit) "✓ O valor confere com um dos acima." else "✗ O valor não confere com nenhum.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (anyHit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                    Text("Toque num valor para copiar.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = results.isNotEmpty(),
                onClick = {
                    copy(
                        results.joinToString("\n\n") { h ->
                            "${h.name}\nCRC32: ${h.crc32}\nMD5: ${h.md5}\nSHA-1: ${h.sha1}\nSHA-256: ${h.sha256}"
                        }
                    )
                }
            ) { Text("Copiar tudo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } }
    )
}
