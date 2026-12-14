package it.filmografo.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.ExtraCard

/** A film's bonus content: one row per clip, grouped by folder (disc). OK plays, holding OK starts over. */
@Composable
fun ExtrasScreen(nav: Nav, id: Long) {
    val tick = rememberRefreshTick()
    val memory = rememberFocusMemory()
    Loaded(load(id, tick, cacheKey = "extras:$id") { Graph.api.extras(id) }) { x ->
        val all = x.sections.flatMap { it.items }
        Box(Modifier.fillMaxSize()) {
            Backdrop(x.backdrop)
            MinimalScrolling {
                LazyColumn(
                    contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 56.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "head") {
                        Column(Modifier.padding(bottom = 14.dp)) {
                            Text(Lang.s.extras, color = pal.accent, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(x.title, style = MaterialTheme.typography.displaySmall, color = pal.text, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 940.dp))
                            MetaLine(listOf(
                                x.year?.toString(), Lang.s.extrasCount(all.size),
                                formatRuntime(((all.sumOf { it.durationMs } + 30_000) / 60_000).toInt()),
                            ), Modifier.padding(top = 10.dp))
                            if (all.isNotEmpty()) Text(Lang.s.extrasHoldHint, color = pal.muted, fontSize = 13.sp,
                                fontFamily = Sans, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    if (all.isEmpty()) item(key = "empty") { Text(Lang.s.noExtras, color = pal.muted) }
                    x.sections.forEachIndexed { si, s ->
                        s.title?.let { title ->
                            item(key = "section:$si") {
                                SectionTitle(title, Modifier.padding(top = if (si == 0) 0.dp else 18.dp, bottom = 2.dp))
                            }
                        }
                        items(s.items, key = { it.id }) { e ->
                            ExtraRow(e, memory.requesterFor(e.id, e == all.first()),
                                onClick = { memory.id = e.id; nav.playExtra(e.id) },
                                onLongClick = { memory.id = e.id; nav.playExtra(e.id, fromStart = true) })
                        }
                    }
                }
            }
        }
        if (all.isNotEmpty()) RestoreFocus(memory, id)
    }
}

@Composable
private fun ExtraRow(e: ExtraCard, focus: FocusRequester?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Tile(onClick, Modifier.widthIn(max = 1000.dp).fillMaxWidth().let { if (focus != null) it.focusRequester(focus) else it },
        focusedScale = 1.02f, container = pal.surface.copy(alpha = 0.88f), onLongClick = onLongClick) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (e.watched) Icons.Default.Check else Icons.Default.PlayArrow, contentDescription = null,
                tint = if (e.watched) pal.watched else pal.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, color = pal.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                val left = if (e.progress > 0f && !e.watched && e.durationMs > 0)
                    Lang.s.minutesLeft((((e.durationMs - e.positionMs) / 60_000).toInt()).coerceAtLeast(1)) else null
                Text(listOfNotNull(e.durationMs.takeIf { it > 0 }?.let { formatTime(it) },
                    if (e.watched) Lang.s.watched else left).joinToString("  ·  "),
                    color = pal.muted, fontSize = 13.sp, fontFamily = Sans, modifier = Modifier.padding(top = 2.dp))
                if (left != null) ProgressLine(e.progress, Modifier.padding(top = 8.dp).widthIn(max = 320.dp))
            }
            if (e.badges.isNotEmpty()) Badges(e.badges.take(3), Modifier.padding(start = 16.dp))
        }
    }
}
