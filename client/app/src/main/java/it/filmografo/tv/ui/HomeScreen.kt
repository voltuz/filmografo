package it.filmografo.tv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card

@Composable
fun HomeScreen(nav: Nav) {
    val tick = rememberRefreshTick()
    val state = load(tick, LibraryRefresh.generation, cacheKey = "home") { Graph.api.home() }
    var focused by remember { mutableStateOf<Card?>(null) }
    val memory = rememberFocusMemory()
    /** The started title whose "resume / start over" menu is open (long press on its card). */
    var menuFor by remember { mutableStateOf<Card?>(null) }

    Loaded(state) { home ->
        if (home.rows.isEmpty()) {
            val refresh = remember { FocusRequester() }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Lang.s.emptyLibrary, color = pal.muted,
                    style = MaterialTheme.typography.bodyLarge)
                RefreshButton(Modifier.focusRequester(refresh))
            }
            RequestFocusOnce(refresh)
            return@Loaded
        }
        val hero = focused ?: home.rows.first().items.firstOrNull()
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(hero?.backdrop ?: hero?.still, transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "backdrop") { Backdrop(it) }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.padding(top = LocalTopInset.current).height(236.dp)) {
                    Hero(hero)
                    // Up from the first row lands here, then on the tab bar.
                    RefreshButton(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 56.dp))
                }
                LazyColumn(
                    contentPadding = PaddingValues(top = 8.dp, bottom = 56.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(home.rows, key = { it.id }) { row ->
                        MediaRow(
                            title = row.title,
                            items = row.items,
                            wide = row.kind == "continue",
                            // Same film can sit in several rows: remember row + card.
                            focusFor = { c, first -> memory.requesterFor(rowKey(row.id, c.id), first && row == home.rows.first()) },
                            onFocus = { focused = it; memory.id = rowKey(row.id, it.id) },
                            onLongClick = { c -> if (c.positionMs > 0 && !c.watched) menuFor = c },
                            onClick = { c ->
                                // "Continua a guardare" goes straight to the player.
                                if (row.kind == "continue") nav.play(c.id) else nav.open(c)
                            },
                        )
                    }
                }
            }
        }
        RestoreFocus(memory)
    }
    menuFor?.let { c ->
        PlayMenu(c, nav, onDismiss = { menuFor = null })
    }
}

/**
 * Long press on a started title: resume, start over, or open its page. OK is still held when this opens, so its
 * repeats and its release are ignored until a fresh press: otherwise letting go would pick the first row.
 */
@Composable
private fun PlayMenu(card: Card, nav: Nav, onDismiss: () -> Unit) {
    fun run(action: () -> Unit) { onDismiss(); action() }
    val first = remember { FocusRequester() }
    var armed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(520.dp).background(pal.surface, CardShape).padding(28.dp)
                .onPreviewKeyEvent { e ->
                    val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    if (!ok || armed) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { armed = true; false } else true
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (card.isEpisode) card.showTitle ?: card.title else card.title, style = MaterialTheme.typography.headlineSmall,
                color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (card.isEpisode) Text("${card.episodeCode} · ${card.title}", color = pal.muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(4.dp))
            MenuRow(Lang.s.resumeFrom(formatTime(card.positionMs)), Icons.Default.PlayArrow, Modifier.focusRequester(first)) {
                run { nav.play(card.id) }
            }
            MenuRow(Lang.s.fromStart, Icons.Outlined.Replay) { run { nav.play(card.id, fromStart = true) } }
            MenuRow(Lang.s.details, Icons.Outlined.Info) { run { nav.open(card) } }
        }
    }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; tryFocus(first) }
}

@Composable
private fun MenuRow(text: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tile(onClick, modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = pal.text, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(text, color = pal.text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun rowKey(rowId: String, cardId: Long) = (rowId.hashCode().toLong() shl 32) or (cardId and 0xffffffffL)

@Composable
private fun Hero(card: Card?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 56.dp, top = 4.dp, end = 56.dp)) {
        if (card == null) return@Column
        val title = if (card.isEpisode) card.showTitle ?: card.title else card.title
        Text(title, style = MaterialTheme.typography.displayMedium, color = pal.text, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 700.dp)) // clear of the refresh button
        MetaLine(
            listOf(
                if (card.isEpisode) "${card.episodeCode} · ${card.title}" else null,
                card.year?.toString(),
                formatRuntime(card.runtimeMin).takeIf { !card.isEpisode },
                card.genres.joinToString(", ").ifEmpty { null },
                card.episodeCount?.let { Lang.s.episodes(it) },
                if (card.progress > 0f && card.positionMs > 0) Lang.s.resumedAt(formatTime(card.positionMs)) else null,
            ),
            Modifier.padding(top = 8.dp),
        )
        if (card.badges.isNotEmpty()) Badges(card.badges, Modifier.padding(top = 12.dp))
        card.overview?.let {
            Text(it, color = pal.text.copy(alpha = 0.82f), maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp).widthIn(max = 680.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
