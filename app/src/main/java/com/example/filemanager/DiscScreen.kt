package com.example.filemanager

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class DiscScan(
    val iso: List<File>,
    val cso: List<File>,
    val merges: List<DiscTools.CueSheet>,
    val mergeNotes: List<String>,
    val m3u: List<DiscTools.M3uPlan>
)

/** Ferramentas de disco: ISO↔CSO, mesclar BINs de uma CUE e playlists .m3u, em lote. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscScreen(storage: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    val initialSelection = remember { DiscHub.files.also { DiscHub.files = emptyList() } }
    val initialFolder = remember {
        val fromBrowser = DiscHub.folder
        DiscHub.folder = null
        fromBrowser
            ?: prefs.getString("disc_folder", null)?.let { File(it) }?.takeIf { it.isDirectory }
            ?: File(storage, "Download").takeIf { it.isDirectory }
            ?: storage
    }
    var selection by remember { mutableStateOf(initialSelection) }
    var folder by remember { mutableStateOf(initialFolder) }
    var recursive by remember { mutableStateOf(false) }
    var deleteOriginals by remember { mutableStateOf(false) }
    var level by remember { mutableIntStateOf(6) }
    var pickFolder by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var scan by remember { mutableStateOf<DiscScan?>(null) }
    var scanning by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<(() -> Unit)?>(null) }

    BackHandler { onClose() }

    LaunchedEffect(selection, folder, recursive, refresh) {
        scanning = true
        scan = withContext(Dispatchers.IO) {
            val roots = if (selection.isNotEmpty()) selection else listOf(folder)
            val files = DiscTools.walk(roots, recursive)
            val cues = DiscTools.scanCues(files.filter { it.extension.equals("cue", ignoreCase = true) })
            val notes = ArrayList<String>()
            if (cues.total == 0) {
                notes.add("Nenhuma .cue aqui. Se cada jogo está na sua própria pasta, ligue \"Incluir subpastas\".")
            } else {
                if (cues.single > 0) notes.add("${cues.single} .cue já usa(m) um BIN só.")
                notes.addAll(cues.issues.take(5))
            }
            DiscScan(
                iso = files.filter { it.extension.equals("iso", ignoreCase = true) },
                cso = files.filter { it.extension.equals("cso", ignoreCase = true) },
                merges = cues.merges,
                mergeNotes = notes,
                m3u = DiscTools.planM3u(files, selection.isNotEmpty())
                    .filter { !File(it.dir, it.name + ".m3u").exists() }
            )
        }
        scanning = false
    }

    fun say(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    /** Roda o trabalho em segundo plano com a janela de progresso e a notificação. */
    fun runTask(title: String, successMessage: String, work: (OpProgress) -> Unit) {
        if (ActiveTask.current != null) {
            say("Já existe uma operação em andamento")
            return
        }
        val progress = OpProgress()
        ActiveTask.start(context, title, progress)
        scope.launch {
            busy = true
            var wasHidden = false
            val failure = withContext(Dispatchers.IO) {
                var message: String? = null
                try {
                    work(progress)
                } catch (e: OperationCancelledException) {
                    message = "Cancelado"
                } catch (e: Exception) {
                    message = e.message ?: e.javaClass.simpleName
                } finally {
                    wasHidden = ActiveTask.finish(message ?: successMessage, message == null)
                }
                message
            }
            busy = false
            refresh++
            if (failure != null || wasHidden) say(failure ?: successMessage)
        }
    }

    fun requestRun(action: () -> Unit) {
        if (deleteOriginals) confirm = action else action()
    }

    fun failIfAny(failures: List<String>) {
        if (failures.isNotEmpty()) error("${failures.size} falha(s): " + failures.joinToString("; "))
    }

    fun convertIsoToCso(list: List<File>) {
        val lvl = level
        val del = deleteOriginals
        runTask("Convertendo ISO para CSO...", "Conversão concluída") { p ->
            p.total = list.sumOf { it.length() }
            val failures = ArrayList<String>()
            for (src in list) {
                p.check()
                p.label = src.name
                val parent = src.parentFile ?: continue
                val dest = FileOps.uniqueTarget(parent, src.nameWithoutExtension + ".cso")
                try {
                    DiscTools.isoToCso(src, dest, lvl, p)
                    if (del) src.delete()
                } catch (e: OperationCancelledException) {
                    throw e
                } catch (e: Exception) {
                    failures.add("${src.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            failIfAny(failures)
        }
    }

    fun convertCsoToIso(list: List<File>) {
        val del = deleteOriginals
        runTask("Convertendo CSO para ISO...", "Conversão concluída") { p ->
            p.total = list.sumOf { DiscTools.csoOriginalSize(it) }
            val failures = ArrayList<String>()
            for (src in list) {
                p.check()
                p.label = src.name
                val parent = src.parentFile ?: continue
                val dest = FileOps.uniqueTarget(parent, src.nameWithoutExtension + ".iso")
                try {
                    DiscTools.csoToIso(src, dest, p)
                    if (del) src.delete()
                } catch (e: OperationCancelledException) {
                    throw e
                } catch (e: Exception) {
                    failures.add("${src.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            failIfAny(failures)
        }
    }

    fun mergeAll(sheets: List<DiscTools.CueSheet>) {
        val del = deleteOriginals
        runTask("Mesclando BINs...", "BINs mesclados") { p ->
            p.total = sheets.sumOf { DiscTools.sheetBytes(it) }
            val failures = ArrayList<String>()
            for (sheet in sheets) {
                p.check()
                val dir = sheet.cue.parentFile ?: continue
                val outDir = File(dir, "Mesclado")
                try {
                    val (bin, cue) = DiscTools.mergeBins(sheet, sheet.cue.nameWithoutExtension, outDir, p)
                    if (del) {
                        DiscTools.deleteOriginals(sheet)
                        bin.renameTo(File(dir, bin.name))
                        cue.renameTo(File(dir, cue.name))
                        outDir.delete() // só apaga se ficou vazia
                    }
                } catch (e: OperationCancelledException) {
                    throw e
                } catch (e: Exception) {
                    failures.add("${sheet.cue.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            failIfAny(failures)
        }
    }

    fun makePlaylists(plans: List<DiscTools.M3uPlan>) {
        runTask("Criando playlists .m3u...", "Playlists criadas") { p ->
            for (plan in plans) {
                p.label = plan.name
                DiscTools.writeM3u(plan)
            }
        }
    }

    val levels = listOf("Rápido (nível 1)" to 1, "Normal (nível 6)" to 6, "Máximo (nível 9)" to 9)
    val s = scan

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ferramentas de disco") },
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
            Text("Origem", style = MaterialTheme.typography.titleMedium)
            if (selection.isNotEmpty()) {
                Text("${selection.size} item(ns) escolhido(s) no navegador")
                OutlinedButton(onClick = { selection = emptyList() }) { Text("Usar uma pasta em vez disso") }
            } else {
                Text(folder.absolutePath, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { pickFolder = true }) { Text("Escolher outra pasta") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = recursive, onCheckedChange = { recursive = it })
                Text("Incluir subpastas")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = deleteOriginals, onCheckedChange = { deleteOriginals = it })
                Text("Apagar os originais depois (definitivo)")
            }
            DropdownField(
                label = "Compressão ao criar CSO",
                valueLabel = levels.first { it.second == level }.first,
                options = levels,
                enabled = true
            ) { level = it }

            if (scanning && s == null) Text("Procurando imagens...")
            if (s != null) {
                ToolCard(
                    title = "ISO → CSO",
                    description = "Comprime ISOs em CSO (PSP, PS2), poupando espaço.",
                    names = s.iso.map { it.name },
                    label = "Converter",
                    enabled = !busy
                ) { requestRun { convertIsoToCso(s.iso) } }
                ToolCard(
                    title = "CSO → ISO",
                    description = "Descomprime CSOs de volta para ISO.",
                    names = s.cso.map { it.name },
                    label = "Converter",
                    enabled = !busy
                ) { requestRun { convertCsoToIso(s.cso) } }
                ToolCard(
                    title = "Mesclar BINs",
                    description = "Junta os BINs de uma CUE (uma faixa por arquivo) num BIN só e cria a CUE nova na pasta \"Mesclado\".",
                    names = s.merges.map { "${it.cue.name} (${it.files.size} BINs)" },
                    label = "Mesclar",
                    enabled = !busy,
                    notes = s.mergeNotes
                ) { requestRun { mergeAll(s.merges) } }
                ToolCard(
                    title = "Playlists .m3u",
                    description = "Cria a .m3u dos jogos de vários discos, achando \"(Disc 1)\", \"(Disc 2)\"... Não sobrescreve as que já existem.",
                    names = s.m3u.map { "${it.name}.m3u (${it.discs.size} discos)" },
                    label = "Criar",
                    enabled = !busy
                ) { makePlaylists(s.m3u) }
            }
            Text(
                "Tudo roda no próprio aparelho e aparece na janela de progresso, com Ocultar e Cancelar. " +
                    "CHD ainda não é suportado.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (pickFolder) {
        FolderPickerDialog(
            title = "Pasta com as imagens",
            root = storage,
            start = folder,
            confirmLabel = "Usar esta pasta",
            onDismiss = { pickFolder = false },
            onPick = {
                folder = it
                prefs.edit().putString("disc_folder", it.absolutePath).apply()
                pickFolder = false
            }
        )
    }
    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Apagar os originais?") },
            text = { Text("Cada original será apagado de vez (sem lixeira) depois que o novo arquivo for criado com sucesso.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    action()
                }) { Text("Continuar") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun ToolCard(
    title: String,
    description: String,
    names: List<String>,
    label: String,
    enabled: Boolean,
    notes: List<String> = emptyList(),
    onClick: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall)
            if (names.isEmpty()) {
                Text(
                    "Nada encontrado",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                names.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                if (names.size > 3) Text("e mais ${names.size - 3}", style = MaterialTheme.typography.bodySmall)
                Button(enabled = enabled, onClick = onClick) { Text("$label ${names.size}") }
            }
            notes.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
