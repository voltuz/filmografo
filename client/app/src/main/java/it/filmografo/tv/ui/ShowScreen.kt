package it.filmografo.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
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

    Loaded(load(id, tick, reload) { Graph.api.item(id) }) { show ->
        var season by rememberSaveable(id) {
            mutableIntStateOf(show.nextUp?.season ?: show.seasons.firstOrNull()?.season ?: 1)
        }
        val episodes = load(id, season, tick, reload) { Graph.api.season(id, season) }
        var focused by remember { mutableStateOf<Card?>(null) }

        Box(Modifier.fillMaxSize()) {
            Backdrop(show.backdrop)
            Column(Modifier.fillMaxSize().padding(top = 40.dp)) {
                Column(Modifier.padding(horizontal = 48.dp)) {
                    Text(show.title, style = MaterialTheme.typography.displaySmall, color = Paper, maxLines = 1)
                    val meta = listOfNotNull(
                        show.year?.toString(), show.genres.take(3).joinToString(", ").ifEmpty { null },
                        show.episodeCount?.let { "${show.watchedCount ?: 0}/$it episodi visti" },
                    ).joinToString("   ·   ")
                    Text(meta, color = Paper.copy(alpha = 0.8f), modifier = Modifier.padding(top = 4.dp))
                    val text = focused?.overview ?: show.overview
                    text?.let {
                        Text(it, color = Paper.copy(alpha = 0.9f), maxLines = 4, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 10.dp).widthIn(max = 820.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 18.dp)) {
                        show.nextUp?.let { nu ->
                            Button(onClick = { nav.play(nu.id) }, modifier = Modifier.focusRequester(playFocus)) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(ButtonDefaults.IconSize))
                                val verb = if (nu.positionMs > 0) "Riprendi" else "Riproduci"
                                Text("  $verb ${nu.episodeCode}")
                            }
                        }
                        OutlinedButton(onClick = {
                            scope.launch { runCatching { Graph.api.setWatched(id, true, season) }; reload++ }
                        }) { Text("Stagione vista") }
                        OutlinedButton(onClick = {
                            scope.launch { runCatching { Graph.api.setWatched(id, false, season) }; reload++ }
                        }) { Text("Stagione non vista") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 20.dp)) {
                        show.seasons.forEach { s ->
                            FilterChip(selected = s.season == season, onClick = { season = s.season }) {
                                Text("${s.title}  ${s.watchedCount}/${s.episodeCount}")
                            }
                        }
                    }
                }
                when (val e = episodes) {
                    is Load.Ok -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        items(e.value, key = { it.id }) { ep ->
                            WideCard(ep, onClick = { nav.item(ep.id) }, width = 300.dp, onFocus = { focused = it })
                        }
                    }
                    else -> Unit
                }
            }
        }
        RequestFocusOnce(playFocus, id)
    }
}
