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
    val m3u: List<DiscTools.M3uPlan>,
    val toChd: List<File>,
    val chd: List<File>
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
    var chdInfo by remember { mutableStateOf<String?>(null) }
    val chdBinary = remember { ChdTools.binary(context) }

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
                    .filter { !File(it.dir, it.name + ".m3u").exists() },
                toChd = files.filter {
                    it.extension.lowercase() in setOf("cue", "gdi", "iso") &&
                        !File(it.parentFile, it.nameWithoutExtension + ".chd").exists()
                },
                chd = files.filter { it.extension.equals("chd", ignoreCase = true) }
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

    /** Roda uma operação do chdman em cada item, com a porcentagem do próprio chdman na barra. */
    fun runChd(
        title: String,
        successMessage: String,
        items: List<File>,
        step: (bin: File, item: File, p: OpProgress, percent: (Double) -> Unit) -> Unit
    ) {
        val bin = chdBinary
        if (bin == null) {
            say("O chdman não está neste APK (veja o README)")
            return
        }
        runTask(title, successMessage) { p ->
            p.total = items.sumOf { it.length().coerceAtLeast(1L) }
            var before = 0L
            val failures = ArrayList<String>()
            for (item in items) {
                p.check()
                p.label = item.name
                val size = item.length().coerceAtLeast(1L)
                try {
                    step(bin, item, p) { pct -> p.done = before + (size * pct / 100.0).toLong() }
                } catch (e: OperationCancelledException) {
                    throw e
                } catch (e: Exception) {
                    failures.add("${item.name}: ${e.message ?: e.javaClass.simpleName}")
                }
                before += size
                p.done = before
            }
            failIfAny(failures)
        }
    }

    fun compressChd(list: List<File>) {
        val del = deleteOriginals
        runChd("Criando CHD...", "CHD criados", list) { bin, item, p, percent ->
            val parent = item.parentFile ?: error("Pasta não encontrada")
            val sheet = if (del && item.extension.equals("cue", ignoreCase = true)) DiscTools.parseCue(item) else null
            val dest = FileOps.uniqueTarget(parent, item.nameWithoutExtension + ".chd")
            ChdTools.compress(bin, item, dest, p, percent)
            if (del) {
                if (sheet != null) DiscTools.deleteOriginals(sheet) else item.delete()
            }
        }
    }

    fun extractChd(list: List<File>) {
        val del = deleteOriginals
        runChd("Extraindo CHD...", "CHD extraídos", list) { bin, item, p, percent ->
            ChdTools.extract(bin, item, item.parentFile ?: error("Pasta não encontrada"), p, percent)
            if (del) item.delete()
        }
    }

    fun verifyChd(list: List<File>) {
        runChd("Verificando CHD...", "CHD verificados, sem erros", list) { bin, item, p, percent ->
            ChdTools.verify(bin, item, p, percent)
        }
    }

    fun showChdInfo(file: File) {
        val bin = chdBinary
        if (bin == null) {
            say("O chdman não está neste APK (veja o README)")
            return
        }
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { ChdTools.info(bin, file) }.getOrElse { "Falhou: ${it.message}" }
            }
            chdInfo = file.name + "\n\n" + text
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

                Text("CHD", style = MaterialTheme.typography.titleMedium)
                if (chdBinary == null) {
                    Text(
                        "O chdman não está neste APK. Para usar o CHD, coloque um chdman estático para ARM64 em " +
                            "app/src/main/jniLibs/arm64-v8a/libchdman.so no repositório e compile de novo (veja o README).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                ToolCard(
                    title = "CUE, GDI ou ISO → CHD",
                    description = "Cria o CHD (CD, ou DVD para ISO grande) ao lado do original.",
                    names = s.toChd.map { it.name },
                    label = "Criar CHD de",
                    enabled = !busy && chdBinary != null
                ) { requestRun { compressChd(s.toChd) } }
                ToolCard(
                    title = "CHD → CUE/BIN ou ISO",
                    description = "Extrai o CHD de volta: CUE e BIN para CD, ISO para DVD.",
                    names = s.chd.map { it.name },
                    label = "Extrair",
                    enabled = !busy && chdBinary != null
                ) { requestRun { extractChd(s.chd) } }
                ToolCard(
                    title = "Verificar CHD",
                    description = "Confere a integridade (SHA-1) dos CHD.",
                    names = s.chd.map { it.name },
                    label = "Verificar",
                    enabled = !busy && chdBinary != null
                ) { verifyChd(s.chd) }
                if (s.chd.isNotEmpty()) {
                    OutlinedButton(enabled = chdBinary != null, onClick = { showChdInfo(s.chd.first()) }) {
                        Text("Informações de ${s.chd.first().name}")
                    }
                }
            }
            Text(
                "Tudo roda no próprio aparelho e aparece na janela de progresso, com Ocultar e Cancelar. " +
                    "O CHD usa o programa chdman (veja o aviso acima).",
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
    chdInfo?.let { text ->
        AlertDialog(
            onDismissRequest = { chdInfo = null },
            title = { Text("Informações do CHD") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { chdInfo = null }) { Text("Fechar") } }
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
