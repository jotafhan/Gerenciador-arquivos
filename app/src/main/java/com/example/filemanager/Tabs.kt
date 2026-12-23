package com.example.filemanager

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

/** Estado guardado de uma guia do navegador (inclui onde a lista estava rolada). */
internal data class TabData(
    val path: String,
    val sort: String,
    val ascending: Boolean,
    val hidden: Boolean,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0
)

internal fun encodeTabs(list: List<TabData>): String =
    list.joinToString("\n") {
        "${it.path}\t${it.sort}\t${it.ascending}\t${it.hidden}\t${it.scrollIndex}\t${it.scrollOffset}"
    }

internal fun decodeTabs(raw: String): List<TabData> =
    raw.split('\n').filter { it.isNotBlank() }.mapNotNull { line ->
        val p = line.split('\t')
        when (p.size) {
            4 -> TabData(p[0], p[1], p[2].toBoolean(), p[3].toBoolean())
            6 -> TabData(
                p[0], p[1], p[2].toBoolean(), p[3].toBoolean(),
                p[4].toIntOrNull() ?: 0, p[5].toIntOrNull() ?: 0
            )
            else -> null
        }
    }

internal class SavedTabs(val tabs: List<TabData>, val active: Int)

/** Lembra as guias abertas (pasta, ordenação e rolagem) para o app abrir como você deixou. */
internal object TabStore {
    private const val PREFS = "ui"
    private const val KEY_TABS = "tabs_v1"
    private const val KEY_ACTIVE = "tabs_active_v1"

    fun load(context: Context): SavedTabs? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TABS, null) ?: return null
        val root = Environment.getExternalStorageDirectory().absolutePath
        val list = decodeTabs(raw).map {
            val okSort = SortKey.entries.any { k -> k.name == it.sort }
            val okPath = File(it.path).isDirectory
            it.copy(
                path = if (okPath) it.path else root,
                sort = if (okSort) it.sort else SortKey.NAME.name,
                scrollIndex = if (okPath) it.scrollIndex else 0,
                scrollOffset = if (okPath) it.scrollOffset else 0
            )
        }
        if (list.isEmpty()) return null
        return SavedTabs(list, prefs.getInt(KEY_ACTIVE, 0).coerceIn(0, list.lastIndex))
    }

    fun save(context: Context, list: List<TabData>, active: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TABS, encodeTabs(list))
            .putInt(KEY_ACTIVE, active)
            .apply()
    }
}

/**
 * Guias na barra do topo, no estilo sublinhado: a ativa fica com uma linha colorida embaixo.
 * ⌂ vai para a raiz, toque troca de guia, ✕ (na guia ativa) fecha, ＋ abre outra.
 */
@Composable
internal fun TabStrip(
    titles: List<String>,
    active: Int,
    showClose: Boolean,
    onHome: () -> Unit,
    onSelect: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onNew: () -> Unit
) {
    val rowState = rememberLazyListState()
    val underline = MaterialTheme.colorScheme.primary
    val strong = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    // Mantém a guia ativa à vista (o ⌂ é o item 0, por isso o +1)
    LaunchedEffect(active, titles.size) {
        rowState.animateScrollToItem((active + 1).coerceIn(0, titles.size))
    }
    LazyRow(state = rowState, verticalAlignment = Alignment.CenterVertically) {
        item {
            AppIcon("⌂", modifier = Modifier.clickable(onClick = onHome).padding(horizontal = 10.dp, vertical = 8.dp))
        }
        itemsIndexed(titles) { index, title ->
            val isActive = index == active
            Row(
                modifier = Modifier
                    .clickable { onSelect(index) }
                    .drawBehind {
                        if (isActive) {
                            val h = 3.dp.toPx()
                            drawRect(underline, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isActive) strong else dim,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.widthIn(max = 110.dp)
                )
                if (isActive && showClose) {
                    Text(
                        "✕",
                        color = dim,
                        modifier = Modifier.clickable { onClose(index) }.padding(start = 8.dp, end = 2.dp)
                    )
                }
            }
        }
        item {
            AppIcon("＋", modifier = Modifier.clickable(onClick = onNew).padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
}

/** Caminho clicável ( / > storage > emulated > 0 ) e, na ponta, quanto do armazenamento está usado. */
@Composable
internal fun BreadcrumbBar(
    path: String,
    rootPath: String,
    usedPercent: Int?,
    onNavigate: (String) -> Unit,
    onPillClick: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState(), reverseScrolling = true),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val dim = MaterialTheme.colorScheme.onSurfaceVariant
                Text("/", color = dim)
                var accumulated = ""
                path.split('/').filter { it.isNotEmpty() }.forEach { part ->
                    accumulated += "/$part"
                    val target = accumulated
                    val navigable = target.startsWith(rootPath)
                    Text("  >  ", color = dim)
                    Text(
                        part,
                        color = if (navigable) MaterialTheme.colorScheme.onSurface else dim,
                        modifier = Modifier
                            .clickable(enabled = navigable) { onNavigate(target) }
                            .padding(vertical = 8.dp)
                    )
                }
            }
            if (usedPercent != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onPillClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppIcon("📊")
                    Text("  $usedPercent%", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
