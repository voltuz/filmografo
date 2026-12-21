package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Detail

/** One circle in a cast or crew row. */
data class PersonChip(val id: Long?, val name: String, val subtitle: String, val profile: String?)

private fun roleLabel(job: String?) = when (job) {
    "Director" -> Lang.s.roleDirector
    "Screenplay", "Writer" -> Lang.s.roleWriter
    "Director of Photography" -> Lang.s.rolePhotography
    "Creator" -> Lang.s.roleCreator
    else -> job.orEmpty()
}

/** Crew in the server's order (director, screenplay, photography); someone with two jobs is one circle. */
fun crewChips(d: Detail): List<PersonChip> {
    val byPerson = LinkedHashMap<String, Pair<it.filmografo.tv.data.CrewMember, MutableList<String>>>()
    for (c in d.crew) {
        val name = c.name ?: continue
        val entry = byPerson.getOrPut(c.id?.toString() ?: name) { c to mutableListOf() }
        val label = roleLabel(c.job)
        if (label !in entry.second) entry.second += label
    }
    return byPerson.values.map { (c, roles) -> PersonChip(c.id, c.name!!, roles.joinToString(" · "), c.profile) }
}

fun castChips(d: Detail): List<PersonChip> =
    d.cast.mapNotNull { c -> c.name?.let { PersonChip(c.id, it, c.character.orEmpty(), c.profile) } }

/**
 * A titled row of round portraits; OK opens the person's page. The circle with [focusKey] == [restoreKey]
 * carries [restore], so coming back from that page lands on it again.
 */
@Composable
fun PeopleRow(
    title: String,
    people: List<PersonChip>,
    nav: Nav,
    rowKey: Int,
    restoreKey: Long,
    restore: FocusRequester,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (people.isEmpty()) return
    // Focusing a circle shows the whole row with its title and some room below: the focused circle grows
    // and glows, and a scroll that stops right at its edge would cut that off.
    val wholeRow = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val entry = rememberRowEntry(list)
    Column(modifier.bringIntoViewRequester(wholeRow)
        .onFocusChanged { if (it.hasFocus) scope.launch { wholeRow.bringIntoView() } }
        .padding(top = 8.dp)) {
        SectionTitle(title)
        // Edge to edge, so the first and last circles have room to lift and glow.
        RowScrolling { LazyRow(Modifier.bleed(56.dp).rowFocus(entry), state = list, horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 56.dp, vertical = 20.dp)) {
            itemsIndexed(people, key = { i, _ -> rowKey * 1000L + i }) { i, p ->
                val key = rowKey * 1000L + i
                Tile({ onOpen(key); nav.person(p.id, p.name) },
                    entry.item(key).width(112.dp).let { if (key == restoreKey) it.focusRequester(restore) else it },
                    focusedScale = 1.04f, container = Color.Transparent) {
                    Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Portrait(p.name, p.profile, 92.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(p.name, color = pal.text, fontSize = 13.sp, fontFamily = Sans, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(p.subtitle, color = pal.muted, fontSize = 12.sp, fontFamily = Sans, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } }
    }
}

/** A round photo, or the initials when TMDB has none. */
@Composable
private fun Portrait(name: String, profile: String?, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(pal.surfaceHigh), contentAlignment = Alignment.Center) {
        val initials = name.split(' ').filter { it.isNotBlank() }.let { w ->
            (w.firstOrNull()?.take(1).orEmpty() + if (w.size > 1) w.last().take(1) else "").uppercase()
        }
        Text(initials, color = pal.muted, fontSize = (size.value * 0.3f).sp, fontFamily = Sans, fontWeight = FontWeight.SemiBold)
        if (profile != null) AsyncImage(img(profile), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** Every title on the NAS a person worked on, one section per role (Regia, Sceneggiatura, … Interpretazioni). */
@Composable
fun PersonScreen(nav: Nav, id: Long?, name: String) {
    val tick = rememberRefreshTick()
    Loaded(load(id, name, tick, LibraryRefresh.generation, cacheKey = "person:${id ?: name}") {
        Graph.api.person(id, name)
    }) { p -> MinimalScrolling {
        val memory = rememberFocusMemory()
        val total = p.sections.flatMap { s -> s.items.map { it.id } }.toSet().size
        LazyVerticalGrid(
            columns = GridCells.Adaptive(156.dp),
            contentPadding = gridPadding(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Portrait(p.name, p.profile, 96.dp)
                    Spacer(Modifier.width(24.dp))
                    // One role only (the usual case): it goes in the subtitle, so the first row of posters fits
                    // on screen under the header.
                    val single = p.sections.singleOrNull()
                    GridHeader(p.name, listOfNotNull(single?.title, Lang.s.titles(total)).joinToString("  ·  "))
                }
            }
            if (total == 0) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(Lang.s.nothingToShow, color = pal.muted, modifier = Modifier.padding(top = 40.dp))
            }
            p.sections.forEachIndexed { si, s ->
                if (p.sections.size > 1) item(span = { GridItemSpan(maxLineSpan) }, key = "title:${s.role}") {
                    Text(s.title, style = MaterialTheme.typography.titleLarge, color = pal.text,
                        modifier = Modifier.padding(top = if (si == 0) 0.dp else 12.dp))
                }
                items(s.items, key = { "${s.role}:${it.id}" }) { c ->
                    // The same title can sit in two sections (directed and written): keys carry the section.
                    val key = (si.toLong() shl 40) or c.id
                    PosterCard(c, { nav.open(c) }, focusRequester = memory.requesterFor(key, si == 0 && c == s.items.first()),
                        onFocus = { memory.id = key })
                }
            }
        }
        if (total > 0) RestoreFocus(memory, total)
    } }
}
