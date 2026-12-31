package com.example.filemanager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Escolhidos no navegador para a tela de verificação por DAT. */
object DatHub {
    var dat: File? = null
    var folder: File? = null
}

/** Verifica uma coleção de ROMs contra um DAT (No-Intro, Redump, MAME): corretas, com nome errado, desconhecidas e faltando. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatScreen(storage: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var dat by remember { mutableStateOf(DatHub.dat.also { DatHub.dat = null }) }
    var folder by remember {
        val fromBrowser = DatHub.folder
        DatHub.folder = null
        mutableStateOf(
            fromBrowser ?: prefs.getString("dat_folder", null)?.let { File(it) }?.takeIf { it.isDirectory } ?: storage
        )
    }
    var recursive by remember { mutableStateOf(true) }
    var pickDat by remember { mutableStateOf(false) }
    var pickFolder by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var fraction by remember { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var report by remember { mutableStateOf<DatReport?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmRename by remember { mutableStateOf(false) }
    var savedReport by remember { mutableStateOf<File?>(null) }

    BackHandler { onClose() }

    fun say(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    fun start() {
        val datFile = dat ?: return
        report = null
        message = null
        running = true
        label = "Lendo o DAT..."
        fraction = 0f
        val rom = folder
        val sub = recursive
        job = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val parsed = DatParser.parse(datFile)
                    DatVerifier.verify(
                        parsed, rom, sub,
                        progress = { name, done, total ->
                            label = name
                            fraction = (done.toFloat() / total).coerceIn(0f, 1f)
                        },
                        check = { ensureActive() }
                    )
                }
            }
            running = false
            result.onSuccess { report = it }
                .onFailure { if (it !is CancellationException) message = "Falhou: ${it.message ?: it.javaClass.simpleName}" }
        }
    }

    fun renameAll(r: DatReport) {
        scope.launch {
            val errors = withContext(Dispatchers.IO) {
                r.rename.mapNotNull { (file, name) -> RenameTools.renameFile(file, name) }
            }
            report = null
            say(
                if (errors.isEmpty()) "${r.rename.size} arquivo(s) renomeado(s). Verifique de novo para atualizar."
                else "${r.rename.size - errors.size} renomeado(s), ${errors.size} erro(s): ${errors.first()}"
            )
        }
    }

    fun saveReport(r: DatReport) {
        scope.launch {
            val out = withContext(Dispatchers.IO) {
                runCatching {
                    val file = FileOps.uniqueTarget(folder, "relatorio-dat.txt")
                    file.writeText(buildString {
                        appendLine("DAT: ${r.title}")
                        appendLine("Jogos no DAT: ${r.gameCount}   Completos: ${r.completeGames}")
                        appendLine("Corretos: ${r.ok.size}   Nome diferente: ${r.rename.size}   Desconhecidos: ${r.unknown.size}")
                        appendLine()
                        appendLine("== Nome diferente (arquivo -> nome do DAT) ==")
                        r.rename.forEach { (f, n) -> appendLine("${f.name} -> $n") }
                        appendLine()
                        appendLine("== Desconhecidos ==")
                        r.unknown.forEach { appendLine(it.name) }
                        appendLine()
                        appendLine("== Faltando (${r.missingGames.size}) ==")
                        r.missingGames.forEach { appendLine(it) }
                    })
                    file
                }
            }
            out.onSuccess { savedReport = it }.onFailure { say("Não consegui salvar: ${it.message}") }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Verificar ROMs (DAT)") },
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
            Text("DAT", style = MaterialTheme.typography.titleMedium)
            Text(dat?.absolutePath ?: "Nenhum escolhido (arquivo .dat ou .xml do No-Intro, Redump ou MAME)", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled = !running, onClick = { pickDat = true }) { Text("Escolher o DAT") }
            Text("Pasta com as ROMs", style = MaterialTheme.typography.titleMedium)
            Text(folder.absolutePath, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled = !running, onClick = { pickFolder = true }) { Text("Escolher a pasta") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = recursive, onCheckedChange = { recursive = it }, enabled = !running)
                Text("Incluir subpastas")
            }
            if (running) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                OutlinedButton(onClick = { job?.cancel(); running = false }) { Text("Cancelar") }
            } else {
                Button(enabled = dat != null, onClick = { start() }) { Text("Verificar") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            report?.let { r ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(r.title, style = MaterialTheme.typography.titleMedium)
                        Text("Jogos no DAT: ${r.gameCount}")
                        Text("Jogos completos: ${r.completeGames}   •   faltando: ${r.missingGames.size}")
                        Text("Arquivos corretos: ${r.ok.size}")
                        Text("Com nome diferente do DAT: ${r.rename.size}")
                        Text("Desconhecidos (não estão no DAT): ${r.unknown.size}")
                    }
                }
                if (r.rename.isNotEmpty()) {
                    Button(onClick = { confirmRename = true }) { Text("Renomear ${r.rename.size} conforme o DAT") }
                }
                OutlinedButton(onClick = { saveReport(r) }) { Text("Salvar relatório (.txt)") }
                ResultList("Nome diferente", r.rename.map { (f, n) -> "${f.name}\n→ $n" })
                ResultList("Desconhecidos", r.unknown.map { it.name })
                ResultList("Faltando no seu acervo", r.missingGames)
            }
        }
    }

    if (pickDat) {
        FilePickerDialog(
            title = "Escolher o DAT",
            root = storage,
            start = dat?.parentFile ?: folder,
            extensions = setOf("dat", "xml"),
            onDismiss = { pickDat = false },
            onPick = { dat = it; report = null; pickDat = false }
        )
    }
    if (pickFolder) {
        FolderPickerDialog(
            title = "Pasta com as ROMs",
            root = storage,
            start = folder,
            confirmLabel = "Usar esta pasta",
            onDismiss = { pickFolder = false },
            onPick = {
                folder = it
                report = null
                prefs.edit().putString("dat_folder", it.absolutePath).apply()
                pickFolder = false
            }
        )
    }
    savedReport?.let { f ->
        AlertDialog(
            onDismissRequest = { savedReport = null },
            title = { Text("Relatório salvo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pasta:\n${f.parentFile?.absolutePath}")
                    Text("Arquivo:\n${f.name}")
                }
            },
            confirmButton = {
                TextButton(onClick = { FileOpener.open(context, f); savedReport = null }) { Text("Abrir") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("caminho", f.absolutePath))
                        say("Caminho copiado")
                    }) { Text("Copiar caminho") }
                    TextButton(onClick = { savedReport = null }) { Text("Fechar") }
                }
            }
        )
    }
    val r = report
    if (confirmRename && r != null) {
        AlertDialog(
            onDismissRequest = { confirmRename = false },
            title = { Text("Renomear conforme o DAT?") },
            text = { Text("${r.rename.size} arquivo(s) vão ganhar o nome que o DAT usa. Nomes já usados recebem \"(1)\".") },
            confirmButton = {
                TextButton(onClick = { confirmRename = false; renameAll(r) }) { Text("Renomear") }
            },
            dismissButton = { TextButton(onClick = { confirmRename = false }) { Text("Cancelar") } }
        )
    }
}

/** Lista curta (as 100 primeiras linhas) de um grupo do relatório. */
@Composable
private fun ResultList(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Text("$title (${lines.size})", style = MaterialTheme.typography.titleSmall)
    lines.take(100).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (lines.size > 100) {
        Text(
            "e mais ${lines.size - 100} (veja tudo no relatório)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
