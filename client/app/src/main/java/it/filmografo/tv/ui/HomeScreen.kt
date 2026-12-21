package it.filmografo.tv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.RemoveCircleOutline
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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
    /** Bumped after a title is taken out of "Continua a guardare" from the long-press menu. */
    var reload by remember { mutableIntStateOf(0) }
    val state = load(tick, reload, LibraryRefresh.generation, cacheKey = "home") { Graph.api.home() }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf<Card?>(null) }
    /** The row holding focus: below the first one the hero shrinks, to leave the row room to show whole. */
    var focusedRow by remember { mutableStateOf<String?>(null) }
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
        val compact = focusedRow != null && focusedRow != home.rows.first().id
        val heroHeight by animateDpAsState(if (compact) HERO_COMPACT else HERO_FULL, tween(250), label = "hero")
        val density = LocalDensity.current
        val rowsScroll = remember(density) { with(density) { RowUnderTitle(RowTitleBand.toPx()) } }
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(hero?.backdrop ?: hero?.still, transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "backdrop") { Backdrop(it) }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.padding(top = LocalTopInset.current).height(heroHeight)) {
                    Hero(hero, compact)
                    // Up from the first row lands here, then on the tab bar. Down goes back to the card you left in
                    // the first row (see RowEntry), not the one nearest the button, at the far right.
                    RefreshButton(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 56.dp))
                }
                VerticalScrolling(rowsScroll) { LazyColumn(
                    contentPadding = PaddingValues(bottom = 56.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(home.rows, key = { it.id }) { row ->
                        MediaRow(
                            title = row.title,
                            items = row.items,
                            wide = row.kind == "continue",
                            // Same film can sit in several rows: remember row + card.
                            focusFor = { c, first -> memory.requesterFor(rowKey(row.id, c.id), first && row == home.rows.first()) },
                            onFocus = { focused = it; focusedRow = row.id; memory.id = rowKey(row.id, it.id) },
                            // Started titles, and every card of "Continua a guardare" (a series' next episode can be unstarted).
                            onLongClick = { c -> if (!c.watched && (c.positionMs > 0 || row.kind == "continue")) menuFor = c },
                            posterWidth = 140.dp,
                            onClick = { c ->
                                // "Continua a guardare" goes straight to the player.
                                if (row.kind == "continue") nav.play(c.id) else nav.open(c)
                            },
                        )
                    }
                } }
            }
        }
        // Coming back from the player, the reload can take away the card that had focus (a film just
        // finished leaves "Continua a guardare"): focus again, on the first card if that one is gone.
        RestoreFocus(memory, key = home)
    }
    menuFor?.let { c ->
        PlayMenu(c, nav, onDismiss = { menuFor = null }, onRemove = {
            // The card goes away: focus its neighbour in the same row (the next one, else the one before).
            val home = (state as? Load.Ok)?.value
            val row = home?.rows?.firstOrNull { r -> r.id == focusedRow }
            val i = row?.items?.indexOfFirst { it.id == c.id } ?: -1
            val neighbour = row?.items?.getOrNull(i + 1) ?: row?.items?.getOrNull(i - 1)
            if (row != null && neighbour != null) memory.id = rowKey(row.id, neighbour.id)
            scope.launch {
                runCatching { Graph.api.resetProgress(c.id) }
                reload++
            }
        })
    }
}

/**
 * Long press on a started title, or on any card of "Continua a guardare": resume, start over, open its page, reset.
 * OK is still held when this opens, so its repeats and its release are ignored until a fresh press: otherwise
 * letting go would pick the first row.
 */
@Composable
private fun PlayMenu(card: Card, nav: Nav, onDismiss: () -> Unit, onRemove: () -> Unit) {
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
            val started = card.positionMs > 0
            MenuRow(if (started) Lang.s.resumeFrom(formatTime(card.positionMs)) else Lang.s.play, Icons.Default.PlayArrow,
                Modifier.focusRequester(first)) {
                run { nav.play(card.id) }
            }
            if (started) MenuRow(Lang.s.fromStart, Icons.Outlined.Replay) { run { nav.play(card.id, fromStart = true) } }
            MenuRow(Lang.s.details, Icons.Outlined.Info) { run { nav.open(card) } }
            // Back to 0 and out of "Continua a guardare" (an episode's series too, until you watch on: server side).
            // A series' unstarted next episode has nothing to reset: the same call only takes the series out.
            MenuRow(if (started) Lang.s.resetProgress else Lang.s.removeFromContinue, Icons.Outlined.RemoveCircleOutline) {
                run(onRemove)
            }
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
private fun Hero(card: Card?, compact: Boolean, modifier: Modifier = Modifier) {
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
        // Below the first row only the title and the info line stay (see HERO_COMPACT).
        AnimatedVisibility(!compact, enter = fadeIn(tween(250)), exit = fadeOut(tween(150))) {
            Column {
                if (card.badges.isNotEmpty()) Badges(card.badges, Modifier.padding(top = 12.dp))
                card.overview?.let {
                    Text(it, color = pal.text.copy(alpha = 0.82f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 12.dp).widthIn(max = 680.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/*
 * Home's space, on a 540 dp screen under the 96 dp tab bar: with the full hero the first row ("Continua a
 * guardare", wide cards) needs about 243 dp; with the compact one a 140 dp poster row needs about 333 dp.
 */
private val HERO_FULL = 196.dp
private val HERO_COMPACT = 100.dp

/**
 * Home's rows: the focused card always sits [band] below the top of the list, which is exactly its row's title
 * band, so the title is never cut and the card (with its glow) shows whole.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private class RowUnderTitle(private val band: Float) : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - band
}
