package it.filmografo.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card
import kotlinx.coroutines.launch

@Composable
fun ShowScreen(nav: Nav, id: Long) {
    val tick = rememberRefreshTick()
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }
    var personKey by rememberSaveable { androidx.compose.runtime.mutableLongStateOf(FocusMemory.NONE) }
    val personFocus = remember { FocusRequester() }
    val page = androidx.compose.foundation.rememberScrollState()

    Loaded(load(id, tick, reload, cacheKey = "item:$id") { Graph.api.item(id) }) { show ->
        var season by rememberSaveable(id) {
            mutableIntStateOf(show.nextUp?.season ?: show.seasons.firstOrNull()?.season ?: 1)
        }
        val episodes = load(id, season, tick, reload, cacheKey = "season:$id:$season") { Graph.api.season(id, season) }
        var focused by remember { mutableStateOf<Card?>(null) }
        val current = show.seasons.firstOrNull { it.season == season }
        // Up/Down into these rows: the button you left, the selected season, the episode you were on (else the
        // first on screen), not whatever sits nearest. Each season's episodes start from the first.
        val buttons = rememberRowEntry()
        val seasons = rememberRowEntry().also { it.preferred = season }
        val episodeList = rememberSaveable(season, saver = androidx.compose.foundation.lazy.LazyListState.Saver) {
            androidx.compose.foundation.lazy.LazyListState()
        }
        val episodeEntry = rememberRowEntry(episodeList)

        Box(Modifier.fillMaxSize()) {
            Backdrop(show.backdrop)
            // Scrolls only to reach the creators and the cast under the episodes.
            MinimalScrolling(page) {
            Column(Modifier.fillMaxSize().verticalScroll(page).padding(top = 40.dp)) {
                Column(Modifier.padding(horizontal = 56.dp)) {
                    Text(show.title, style = MaterialTheme.typography.displayMedium, color = pal.text, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    MetaLine(listOf(
                        show.year?.toString(), show.genres.take(3).joinToString(", ").ifEmpty { null },
                        show.episodeCount?.let { Lang.s.ofEpisodesWatched(show.watchedCount ?: 0, it) },
                    ), Modifier.padding(top = 6.dp))
                    val text = focused?.let { f -> f.overview?.let { "${f.episodeCode} · ${f.title} — $it" } } ?: show.overview
                    Text(text ?: "", color = pal.text.copy(alpha = 0.86f), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp).widthIn(max = 820.dp).height(78.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 14.dp)
                        .onFocusChanged { if (it.hasFocus) personKey = FocusMemory.NONE }.rowEntry(buttons)) {
                        show.nextUp?.let { nu ->
                            PillButton("${if (nu.positionMs > 0) Lang.s.resume else Lang.s.play} ${nu.episodeCode}",
                                { nav.play(nu.id) }, buttons.item("play").focusRequester(playFocus), Icons.Default.PlayArrow, primary = true)
                        }
                        val allSeen = current != null && current.episodeCount > 0 && current.watchedCount == current.episodeCount
                        PillButton(if (allSeen) Lang.s.seasonWatched else Lang.s.markSeasonWatched, {
                            scope.launch { runCatching { Graph.api.setWatched(id, !allSeen, season) }; reload++ }
                        }, buttons.item("seen"), icon = if (allSeen) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, selected = allSeen)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 26.dp).rowEntry(seasons)) {
                        show.seasons.forEach { s ->
                            PillButton("${s.title}  ${s.watchedCount}/${s.episodeCount}", { season = s.season },
                                seasons.item(s.season), selected = s.season == season)
                        }
                    }
                }
                when (val e = episodes) {
                    is Load.Ok -> RowScrolling { LazyRow(
                        state = episodeList,
                        modifier = Modifier.rowFocus(episodeEntry),
                        // Generous top gap: keeps the season pills clear of the episode cards,
                        // which grow and glow on focus.
                        contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 22.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        items(e.value, key = { it.id }) { ep ->
                            WideCard(ep, onClick = { nav.item(ep.id) }, modifier = episodeEntry.item(ep.id), width = 320.dp, showShowTitle = false,
                                onFocus = { focused = it })
                        }
                    } }
                    else -> Unit
                }
                Column(Modifier.padding(start = 56.dp, end = 56.dp, bottom = 56.dp)) {
                    // Under the "Ideazione" title the role would only repeat it.
                    PeopleRow(Lang.s.roleCreator, crewChips(show).map { it.copy(subtitle = "") }, nav, 1, personKey, personFocus, onOpen = { personKey = it })
                    PeopleRow("Cast", castChips(show), nav, 2, personKey, personFocus, onOpen = { personKey = it },
                        modifier = Modifier.padding(top = 18.dp))
                }
            }
            }
        }
        // One call, not one per case: see DetailScreen.
        RequestFocusOnce(if (personKey != FocusMemory.NONE) personFocus else playFocus, id, fallback = playFocus)
    }
}
