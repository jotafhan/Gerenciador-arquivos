package com.example.filemanager

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** Tela "Rede": lista de conexões salvas e, ao tocar numa, o navegador do servidor. */
@Composable
internal fun NetworkScreen(storage: File, onClose: () -> Unit) {
    var connection by remember {
        val wanted = TransferHub.openConnectionId
        TransferHub.openConnectionId = null
        mutableStateOf<Connection?>(wanted?.let { id -> ConnectionStore.items.firstOrNull { it.id == id } })
    }
    val conn = connection
    if (conn == null) {
        ConnectionsScreen(onClose = onClose, onConnect = { connection = it })
    } else {
        RemoteBrowser(conn = conn, storage = storage, onBack = { connection = null })
    }
}

private fun protocolIcon(p: Protocol): String = when (p) {
    Protocol.FTP -> "📡"
    Protocol.SFTP -> "🔐"
    Protocol.SMB -> "🖥️"
    Protocol.WEBDAV -> "☁️"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionsScreen(onClose: () -> Unit, onConnect: (Connection) -> Unit) {
    val context = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Connection?>(null) }
    var actionsFor by remember { mutableStateOf<Connection?>(null) }
    var confirmDelete by remember { mutableStateOf<Connection?>(null) }

    BackHandler { onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Rede") },
                navigationIcon = { TextButton(onClick = onClose) { AppIcon("←") } },
                actions = { TextButton(onClick = { creating = true }) { Text("＋ Nova") } }
            )
        }
    ) { padding ->
        if (ConnectionStore.items.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Nenhuma conexão ainda.\nToque em ＋ Nova para adicionar FTP, SFTP, SMB ou WebDAV.",
                    modifier = Modifier.padding(32.dp)
                )
            }
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                items(ConnectionStore.items, key = { it.id }) { c ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickableCompat(onClick = { onConnect(c) }, onLongClick = { actionsFor = c })
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(protocolIcon(c.protocol), size = 28.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val where = if (c.protocol == Protocol.WEBDAV) c.host else "${c.host}:${c.port}"
                            Text(
                                "${c.protocol.label} • $where",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { actionsFor = c }) { AppIcon("⋮") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (creating) {
        ConnectionDialog(
            initial = null,
            onDismiss = { creating = false },
            onSave = { ConnectionStore.upsert(context, it); creating = false }
        )
    }
    editing?.let { c ->
        ConnectionDialog(
            initial = c,
            onDismiss = { editing = null },
            onSave = { ConnectionStore.upsert(context, it); editing = null }
        )
    }
    actionsFor?.let { c ->
        AlertDialog(
            onDismissRequest = { actionsFor = null },
            title = { Text(c.name) },
            text = {
                Column {
                    TextButton(onClick = { actionsFor = null; onConnect(c) }) { Text("Conectar") }
                    TextButton(onClick = { actionsFor = null; editing = c }) { Text("Editar") }
                    TextButton(onClick = { actionsFor = null; confirmDelete = c }) { Text("Excluir") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { actionsFor = null }) { Text("Fechar") } }
        )
    }
    confirmDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Excluir conexão") },
            text = { Text("Remover \"${c.name}\" da lista? Nada é apagado no servidor.") },
            confirmButton = {
                TextButton(onClick = { ConnectionStore.remove(context, c.id); confirmDelete = null }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    this.combinedClickable(onClick = onClick, onLongClick = onLongClick)

@Composable
private fun ConnectionDialog(initial: Connection?, onDismiss: () -> Unit, onSave: (Connection) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var protocol by remember { mutableStateOf(initial?.protocol ?: Protocol.SFTP) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: Protocol.SFTP.defaultPort).toString()) }
    var user by remember { mutableStateOf(initial?.user ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var showPwd by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(initial?.share ?: "") }
    var domain by remember { mutableStateOf(initial?.domain ?: "") }
    var secure by remember { mutableStateOf(initial?.secure ?: false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    fun build() = Connection(
        id = initial?.id ?: UUID.randomUUID().toString(),
        name = name.trim().ifBlank { host.trim() },
        protocol = protocol,
        host = host.trim(),
        port = port.toIntOrNull() ?: protocol.defaultPort,
        user = user.trim(),
        password = password,
        share = share.trim(),
        domain = domain.trim(),
        secure = secure
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nova conexão" else "Editar conexão") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Nome") }, modifier = Modifier.fillMaxWidth()
                )
                DropdownField(
                    label = "Protocolo",
                    valueLabel = protocol.label,
                    options = Protocol.entries.map { it.label to it },
                    enabled = true
                ) { p ->
                    if (port == protocol.defaultPort.toString()) port = p.defaultPort.toString()
                    protocol = p
                    testResult = null
                }
                OutlinedTextField(
                    value = host, onValueChange = { host = it }, singleLine = true,
                    label = {
                        Text(if (protocol == Protocol.WEBDAV) "Endereço (https://servidor/pasta)" else "Servidor (IP ou nome)")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (protocol != Protocol.WEBDAV) {
                    OutlinedTextField(
                        value = port, onValueChange = { port = it.filter(Char::isDigit) }, singleLine = true,
                        label = { Text("Porta") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = user, onValueChange = { user = it }, singleLine = true,
                    label = { Text("Usuário (vazio = anônimo)") }, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, singleLine = true,
                    label = { Text("Senha") },
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(onClick = { showPwd = !showPwd }) { Text(if (showPwd) "Ocultar" else "Ver") } },
                    modifier = Modifier.fillMaxWidth()
                )
                if (protocol == Protocol.SMB) {
                    OutlinedTextField(
                        value = share, onValueChange = { share = it }, singleLine = true,
                        label = { Text("Compartilhamento (vazio = listar todos)") }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = domain, onValueChange = { domain = it }, singleLine = true,
                        label = { Text("Domínio (opcional)") }, modifier = Modifier.fillMaxWidth()
                    )
                }
                if (protocol == Protocol.FTP) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = secure, onCheckedChange = { secure = it })
                        Text("Usar FTPS (TLS explícito)")
                    }
                }
                testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = host.isNotBlank(), onClick = { onSave(build()) }) { Text("Salvar") }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = host.isNotBlank() && !testing,
                    onClick = {
                        testing = true
                        testResult = "Testando..."
                        val c = build()
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                runCatching { RemoteClients.open(c).use { it.list(it.rootPath).size } }
                            }
                            testing = false
                            testResult = r.fold(
                                { "Conexão ok ($it itens na raiz)" },
                                { "Falhou: ${it.message ?: it.javaClass.simpleName}" }
                            )
                        }
                    }
                ) { Text("Testar") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        }
    )
}

private sealed interface RemoteDialog {
    data object NewFolder : RemoteDialog
    data object Sync : RemoteDialog
    data class Rename(val entry: RemoteEntry) : RemoteDialog
    data class Delete(val entries: List<RemoteEntry>) : RemoteDialog
    data class DownloadTo(val entries: List<RemoteEntry>) : RemoteDialog
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun RemoteBrowser(conn: Connection, storage: File, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var path by remember { mutableStateOf("") } // "" = pasta inicial do servidor
    var shownPath by remember { mutableStateOf("/") }
    var entries by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<RemoteDialog?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(conn.id, path, refresh) {
        loading = true
        error = null
        selected = emptySet()
        val result = withContext(Dispatchers.IO) {
            runCatching {
                RemoteClients.open(conn).use { c ->
                    val p = if (path.isEmpty()) c.rootPath else path
                    p to c.list(p).sortedWith(
                        compareByDescending<RemoteEntry> { it.isDir }.thenBy { it.name.lowercase() }
                    )
                }
            }
        }
        loading = false
        result.onSuccess {
            shownPath = it.first
            entries = it.second
        }.onFailure {
            error = it.message ?: it.javaClass.simpleName
            entries = emptyList()
        }
    }

    val canGoUp = shownPath.trimEnd('/').isNotEmpty()
    fun goUp() {
        path = parentRemote(shownPath)
    }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            canGoUp -> goUp()
            else -> onBack()
        }
    }

    fun say(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    /** Roda uma operação de rede em segundo plano, com a janela de progresso e a notificação. */
    fun runTransfer(
        title: String,
        successMessage: String,
        onDone: (() -> Unit)? = null,
        work: (OpProgress) -> Unit
    ) {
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
            if (failure == null) onDone?.invoke()
            if (failure != null || wasHidden) say(failure ?: successMessage)
        }
    }

    var syncPlan by remember { mutableStateOf<SyncPlan?>(null) }
    var planningJob by remember { mutableStateOf<Job?>(null) }

    fun startPlan(o: SyncOptions) {
        val root = shownPath
        planningJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    RemoteClients.open(conn).use { c -> SyncTools.plan(c, o, root) { ensureActive() } }
                }
            }
            planningJob = null
            result.onSuccess { syncPlan = it }
                .onFailure { if (it !is CancellationException) say("Falhou: ${it.message ?: it.javaClass.simpleName}") }
        }
    }

    fun openRemote(e: RemoteEntry) {
        val dir = File(context.cacheDir, "remote_preview/${conn.id}")
        dir.mkdirs()
        val target = File(dir, e.name)
        runTransfer("Abrindo ${e.name}...", "Pronto", onDone = { FileOpener.open(context, target) }) { p ->
            p.total = e.size
            p.label = e.name
            RemoteClients.open(conn).use { c ->
                FileOutputStream(target).use { out -> c.download(e.path, out, p) }
            }
        }
    }

    val list = entries.orEmpty()
    val chosen = list.filter { it.path in selected }
    val localClip = TransferHub.localClip

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${selected.size} selecionado(s)") },
                    navigationIcon = { TextButton(onClick = { selected = emptySet() }) { AppIcon("✕") } },
                    actions = {
                        TextButton(onClick = { dialog = RemoteDialog.DownloadTo(chosen) }) { AppIcon("⬇️") }
                        TextButton(onClick = {
                            TransferHub.remoteClip = RemoteClip(conn, chosen)
                            selected = emptySet()
                            say("Copiado. Volte e toque em Colar aqui numa pasta do celular")
                        }) { AppIcon("📋") }
                        if (chosen.size == 1) {
                            TextButton(onClick = { dialog = RemoteDialog.Rename(chosen.first()) }) { AppIcon("✏️") }
                        }
                        TextButton(onClick = { dialog = RemoteDialog.Delete(chosen) }) { AppIcon("🗑️") }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(conn.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                shownPath,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        TextButton(onClick = { if (canGoUp) goUp() else onBack() }) { AppIcon("←") }
                    },
                    actions = {
                        TextButton(onClick = { refresh++ }) { AppIcon("🔄") }
                        Box {
                            TextButton(onClick = { menuOpen = true }) { AppIcon("⋮") }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Nova pasta") },
                                    onClick = { menuOpen = false; dialog = RemoteDialog.NewFolder }
                                )
                                DropdownMenuItem(
                                    text = { Text("Sincronizar pasta...") },
                                    onClick = { menuOpen = false; dialog = RemoteDialog.Sync }
                                )
                                DropdownMenuItem(
                                    text = { Text("Selecionar tudo") },
                                    onClick = { menuOpen = false; selected = list.map { it.path }.toSet() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Desconectar") },
                                    onClick = { menuOpen = false; onBack() }
                                )
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (localClip != null && selected.isEmpty()) {
                CompactBottomBar {
                    Text(
                        "${localClip.paths.size} do celular para ${if (localClip.move) "mover" else "enviar"}",
                        modifier = Modifier.padding(start = 16.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { TransferHub.localClip = null }) { Text("Cancelar") }
                    Button(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        onClick = {
                            val dest = shownPath
                            runTransfer(
                                "Enviando...", "Envio concluído",
                                onDone = { TransferHub.localClip = null }
                            ) { p ->
                                val files = localClip.paths.map { File(it) }.filter { it.exists() }
                                p.total = RemoteTransfer.localTotal(files)
                                RemoteClients.open(conn).use { c -> RemoteTransfer.upload(c, files, dest, p) }
                                if (localClip.move) files.forEach { Trash.moveToTrash(storage, it) }
                            }
                        }
                    ) { Text("Enviar para cá") }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading || busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val err = error
            when {
                err != null -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Não foi possível abrir:\n$err")
                    TextButton(onClick = { refresh++ }) { Text("Tentar de novo") }
                }
                !loading && list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Pasta vazia")
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.path }) { e ->
                        val isSel = e.path in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isSel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selected.isNotEmpty() ->
                                                selected = if (isSel) selected - e.path else selected + e.path
                                            e.isDir -> path = e.path
                                            else -> openRemote(e)
                                        }
                                    },
                                    onLongClick = { selected = if (isSel) selected - e.path else selected + e.path }
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(if (e.isDir) "📁" else iconFor(File(e.name)), size = 28.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val date = if (e.modified > 0) DateFormat.getDateTimeInstance(
                                    DateFormat.SHORT, DateFormat.SHORT
                                ).format(Date(e.modified)) else ""
                                val size = if (e.isDir) "" else Formatter.formatFileSize(context, e.size)
                                Text(
                                    listOf(size, date).filter { it.isNotEmpty() }.joinToString("  •  "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (planningJob != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Analisando...") },
            text = { Text("Comparando as pastas. Pastas grandes no servidor podem demorar.") },
            confirmButton = { TextButton(onClick = { planningJob?.cancel(); planningJob = null }) { Text("Cancelar") } }
        )
    }
    syncPlan?.let { plan ->
        SyncReviewDialog(
            plan = plan,
            onDismiss = { syncPlan = null },
            onRun = {
                syncPlan = null
                runTransfer("Sincronizando...", "Sincronização concluída") { p ->
                    RemoteClients.open(conn).use { c -> SyncTools.execute(c, plan, storage, p) }
                }
            }
        )
    }

    when (val d = dialog) {
        null -> {}
        RemoteDialog.Sync -> SyncOptionsDialog(
            remotePath = shownPath,
            storage = storage,
            onDismiss = { dialog = null },
            onAnalyze = { options ->
                dialog = null
                startPlan(options)
            }
        )
        RemoteDialog.NewFolder -> TextInputDialog(
            title = "Nova pasta", label = "Nome", initial = "", confirmLabel = "Criar",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                val dest = joinRemote(shownPath, name.trim())
                runTransfer("Criando pasta...", "Pasta criada") { _ ->
                    RemoteClients.open(conn).use { it.mkdir(dest) }
                }
            }
        )
        is RemoteDialog.Rename -> TextInputDialog(
            title = "Renomear", label = "Novo nome", initial = d.entry.name, confirmLabel = "Renomear",
            onDismiss = { dialog = null },
            onConfirm = { name ->
                dialog = null
                val dest = joinRemote(parentRemote(d.entry.path), name.trim())
                runTransfer("Renomeando...", "Renomeado") { _ ->
                    RemoteClients.open(conn).use { it.rename(d.entry, dest) }
                }
            }
        )
        is RemoteDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Excluir no servidor") },
            text = { Text("Excluir ${d.entries.size} item(ns) definitivamente? O servidor não tem lixeira, então não dá para desfazer.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    runTransfer("Excluindo...", "Excluído") { _ ->
                        RemoteClients.open(conn).use { c -> d.entries.forEach { c.delete(it) } }
                    }
                }) { Text("Excluir") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
        )
        is RemoteDialog.DownloadTo -> FolderPickerDialog(
            title = "Baixar para...",
            root = storage,
            start = File(storage, "Download").takeIf { it.isDirectory } ?: storage,
            confirmLabel = "Baixar aqui",
            onDismiss = { dialog = null },
            onPick = { dest ->
                dialog = null
                runTransfer("Baixando...", "Download concluído") { p ->
                    RemoteClients.open(conn).use { c ->
                        p.label = "Contando arquivos..."
                        p.total = RemoteTransfer.remoteTotal(c, d.entries, p)
                        RemoteTransfer.download(c, d.entries, dest, p)
                    }
                }
            }
        )
    }
}
