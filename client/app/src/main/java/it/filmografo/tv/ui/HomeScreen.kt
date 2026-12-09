package it.filmografo.tv.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card

@Composable
fun HomeScreen(nav: Nav) {
    val tick = rememberRefreshTick()
    val state = load(tick) { Graph.api.home() }
    var focused by remember { mutableStateOf<Card?>(null) }
    val firstFocus = remember { FocusRequester() }

    Loaded(state) { home ->
        if (home.rows.isEmpty()) {
            CenterText("La libreria è vuota. Il server sta ancora scansionando?")
            return@Loaded
        }
        Box(Modifier.fillMaxSize()) {
            Backdrop(focused?.backdrop ?: focused?.still)
            Column(Modifier.fillMaxSize()) {
                Hero(focused, Modifier.height(230.dp))
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(home.rows, key = { it.id }) { row ->
                        MediaRow(
                            title = row.title,
                            items = row.items,
                            wide = row.kind == "continue",
                            firstFocus = if (row == home.rows.first()) firstFocus else null,
                            onFocus = { focused = it },
                            onClick = { c ->
                                // "Continue watching" goes straight to the player.
                                if (row.kind == "continue") nav.play(c.id) else nav.open(c)
                            },
                        )
                    }
                }
            }
        }
        RequestFocusOnce(firstFocus)
    }
}

@Composable
private fun Hero(card: Card?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 48.dp, top = 36.dp, end = 48.dp)) {
        if (card == null) return@Column
        val title = if (card.isEpisode) card.showTitle ?: card.title else card.title
        Text(title, style = MaterialTheme.typography.displaySmall, color = Paper, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        val meta = buildList {
            if (card.isEpisode) add("${card.episodeCode} · ${card.title}")
            card.year?.let { add(it.toString()) }
            card.episodeCount?.let { add("$it episodi") }
            if (card.progress > 0f && card.positionMs > 0) add("ripreso a ${formatTime(card.positionMs)}")
        }.joinToString("   ")
        if (meta.isNotEmpty()) Text(meta, color = Muted, modifier = Modifier.padding(top = 6.dp))
        if (card.badges.isNotEmpty()) Badges(card.badges, Modifier.padding(top = 10.dp))
        card.overview?.let {
            Text(it, color = Paper.copy(alpha = 0.85f), maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp).widthIn(max = 640.dp),
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}
