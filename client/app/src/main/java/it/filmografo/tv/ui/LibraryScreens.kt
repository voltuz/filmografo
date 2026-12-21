package it.filmografo.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card as CardData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun gridPadding() = PaddingValues(start = 56.dp, end = 56.dp, bottom = 56.dp, top = LocalTopInset.current + 8.dp)

@Composable
fun PosterGrid(cards: List<CardData>, nav: Nav, header: @Composable () -> Unit = {}) {
    val memory = rememberFocusMemory()
    val grid = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(156.dp),
        state = grid,
        contentPadding = gridPadding(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.downInto { memory.entryIn(grid) }) { header() } }
        if (cards.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(Lang.s.nothingToShow, color = pal.muted, modifier = Modifier.padding(top = 40.dp))
            }
        }
        items(cards, key = { it.id }) { c ->
            PosterCard(c, { nav.open(c) }, focusRequester = memory.requesterFor(c.id, c == cards.first()),
                onFocus = { memory.id = it.id })
        }
    }
    if (cards.isNotEmpty()) RestoreFocus(memory, cards.size)
}

@Composable
internal fun GridHeader(title: String, subtitle: String? = null, trailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(end = 20.dp)) {
            Text(title, style = MaterialTheme.typography.headlineLarge, color = pal.text)
            subtitle?.let { Text(it, color = pal.muted, style = MaterialTheme.typography.bodyMedium) }
        }
        trailing()
    }
}

/** Sort key, label, and whether its normal order is ascending (A→Z) rather than newest/highest first. */
private fun sorts(s: Strings) = listOf(Triple("title", s.sortTitle, true), Triple("added", s.sortAdded, false),
    Triple("year", s.sortYear, false), Triple("rating", s.sortRating, false))

/** The sort pills of a library tab. The selected one shows its direction; pressing it again flips it. */
@Composable
private fun SortButtons(sort: String, reverse: Boolean, onChange: (sort: String, reverse: Boolean) -> Unit) {
    sorts(Lang.s).forEach { (key, label, ascending) ->
        val selected = sort == key
        val up = ascending != reverse
        PillButton(label, { if (selected) onChange(key, !reverse) else onChange(key, false) }, selected = selected,
            trailingIcon = if (!selected) null else if (up) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward)
    }
}

@Composable
fun MoviesScreen(nav: Nav) {
    var sort by rememberSaveable { mutableStateOf("title") }
    var reverse by rememberSaveable { mutableStateOf(false) }
    val tick = rememberRefreshTick()
    val gen = LibraryRefresh.generation
    Loaded(load(sort, reverse, tick, gen, cacheKey = "movies:$sort:$reverse") { Graph.api.movies(sort, reverse) }) { movies ->
        PosterGrid(movies, nav) {
            GridHeader(Lang.s.tabMovies, Lang.s.titles(movies.size)) {
                SortButtons(sort, reverse) { s, r -> sort = s; reverse = r }
                Spacer(Modifier.weight(1f))
                RefreshButton()
            }
        }
    }
}

@Composable
fun ShowsScreen(nav: Nav) {
    var sort by rememberSaveable { mutableStateOf("title") }
    var reverse by rememberSaveable { mutableStateOf(false) }
    val tick = rememberRefreshTick()
    val gen = LibraryRefresh.generation
    Loaded(load(sort, reverse, tick, gen, cacheKey = "shows:$sort:$reverse") { Graph.api.shows(sort, reverse) }) { shows ->
        PosterGrid(shows, nav) {
            GridHeader(Lang.s.tabShows, Lang.s.shows(shows.size)) {
                SortButtons(sort, reverse) { s, r -> sort = s; reverse = r }
                Spacer(Modifier.weight(1f))
                RefreshButton()
            }
        }
    }
}

@Composable
fun CollectionsScreen(nav: Nav) {
    Loaded(load(LibraryRefresh.generation, cacheKey = "collections") { Graph.api.collections() }) { cols ->
        // Back from a collection lands on the tile you opened (collection ids are strings: remember their hash).
        val memory = rememberFocusMemory()
        val grid = rememberLazyGridState()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(300.dp),
            state = grid,
            contentPadding = gridPadding(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(26.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.downInto { memory.entryIn(grid, keyOf = { (it as? String)?.hashCode()?.toLong() }) }) {
                    GridHeader(Lang.s.tabCollections, Lang.s.collectionsSubtitle) { Spacer(Modifier.weight(1f)); RefreshButton() }
                }
            }
            items(cols, key = { it.id }) { c ->
                Column {
                    val key = c.id.hashCode().toLong()
                    Tile({ nav.collection(c.id) }, Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        .remembering(memory, key, c == cols.first()), focusedScale = 1.05f) {
                        Row(Modifier.fillMaxSize()) {
                            c.posters.take(4).forEach { p ->
                                AsyncImage(img(p), null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize())
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(c.title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp), color = pal.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${kindLabel(c.kind)} · ${Lang.s.films(c.count)}", color = pal.muted, fontSize = 13.sp, fontFamily = Sans)
                }
            }
        }
        if (cols.isNotEmpty()) RestoreFocus(memory, cols.size)
    }
}

/** A tile that [memory] can focus again: the remembered one, or the first when nothing is remembered yet. */
private fun Modifier.remembering(memory: FocusMemory, key: Long, isFirst: Boolean): Modifier {
    val requester = memory.requesterFor(key, isFirst)
    return (if (requester != null) focusRequester(requester) else this)
        .onFocusChanged { if (it.isFocused) memory.id = key }
}

private fun kindLabel(kind: String) = when (kind) {
    "director" -> Lang.s.kindDirector; "saga" -> Lang.s.kindSaga; "genre" -> Lang.s.kindGenre
    "decade" -> Lang.s.kindDecade; "criterion" -> Lang.s.kindCriterion; else -> kind
}

@Composable
fun CollectionScreen(nav: Nav, id: String) {
    val tick = rememberRefreshTick()
    val title = if (id == "criterion") "Criterion Collection" else id.substringAfter(":")
    Loaded(load(id, tick, LibraryRefresh.generation, cacheKey = "collection:$id") { Graph.api.collection(id) }) { cards ->
        PosterGrid(cards, nav) { GridHeader(title, Lang.s.films(cards.size)) }
    }
}

@Composable
fun ListsScreen(nav: Nav) {
    val tick = rememberRefreshTick()
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    Loaded(load(tick, reload, cacheKey = "lists") { Graph.api.lists() }) { lists ->
        val memory = rememberFocusMemory()
        val grid = rememberLazyGridState()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(300.dp),
            state = grid,
            contentPadding = gridPadding(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { GridHeader(Lang.s.tabLists, Lang.s.listsSubtitle) }
            items(lists, key = { it.id }) { l ->
                Tile({ nav.list(l.id) }, Modifier.fillMaxWidth().height(96.dp)
                    .remembering(memory, l.id, l == lists.first()), focusedScale = 1.04f,
                    container = pal.surfaceHigh) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Outlined.List, null, tint = pal.accent, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(l.name, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), color = pal.text)
                            Text(Lang.s.titles(l.count), color = pal.muted, fontSize = 13.sp, fontFamily = Sans)
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                // Up from here returns to the list you came down from, if it is on screen.
                Row(Modifier.padding(top = 18.dp).upInto { memory.entryIn(grid, orFirst = false) },
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val create = {
                        val n = newName.trim()
                        if (n.isNotEmpty()) scope.launch { runCatching { Graph.api.createList(n) }; newName = ""; reload++ }
                    }
                    TvTextField(newName, { newName = it }, Lang.s.newListName, Modifier.width(380.dp), onDone = { create() })
                    PillButton(Lang.s.createList, { create() }, icon = Icons.Default.Add)
                }
            }
        }
        if (lists.isNotEmpty()) RestoreFocus(memory, lists.size)
    }
}

@Composable
fun ListScreen(nav: Nav, id: Long) {
    val tick = rememberRefreshTick()
    val scope = rememberCoroutineScope()
    val lists = load(Unit, cacheKey = "lists") { Graph.api.lists() }
    val name = (lists as? Load.Ok)?.value?.firstOrNull { it.id == id }?.name ?: Lang.s.listFallback
    Loaded(load(id, tick, cacheKey = "list:$id") { Graph.api.list(id) }) { cards ->
        PosterGrid(cards, nav) {
            GridHeader(name, Lang.s.titles(cards.size)) {
                if (id != it.filmografo.tv.data.Api.WATCHLIST) {
                    PillButton(Lang.s.deleteList, {
                        scope.launch { runCatching { Graph.api.deleteList(id) }; nav.back() }
                    }, icon = androidx.compose.material.icons.Icons.Default.Delete)
                }
            }
        }
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CardData>>(emptyList()) }
    val field = remember { FocusRequester() }
    val memory = rememberFocusMemory()
    val grid = rememberLazyGridState()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        results = runCatching { Graph.api.search(query) }.getOrDefault(emptyList())
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(156.dp),
        state = grid,
        contentPadding = gridPadding(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            // Down (or Done on the keyboard) goes to the result you were on, else the first one.
            Column(Modifier.padding(top = 8.dp).downInto { memory.entryIn(grid) }) {
                Text(Lang.s.tabSearch, style = MaterialTheme.typography.headlineLarge, color = pal.text)
                Spacer(Modifier.height(14.dp))
                TvTextField(query, { query = it }, Lang.s.searchHint, Modifier.width(640.dp).focusRequester(field),
                    onDone = { if (!tryFocus(memory.entryIn(grid))) focusManager.moveFocus(FocusDirection.Down) },
                    leading = { Icon(Icons.Outlined.Search, null, tint = pal.muted, modifier = Modifier.size(22.dp)) })
                if (query.isNotBlank() && results.isEmpty()) {
                    Text(Lang.s.noResults(query), color = pal.muted, modifier = Modifier.padding(top = 18.dp))
                }
            }
        }
        items(results, key = { it.id }) { c ->
            PosterCard(c, { nav.open(c) }, focusRequester = memory.requesterFor(c.id, c == results.first()),
                onFocus = { memory.id = it.id })
        }
    }
    RequestFocusOnce(field)
}

/**
 * Pill-shaped, D-pad friendly text field. Moving onto it only focuses the pill: the
 * on-screen keyboard opens when OK is pressed on it, and arrows, Back or Done leave typing.
 */
@Composable
fun TvTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    onDone: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val pill = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun stopEditing() {
        keyboard?.hide()
        pill.requestFocus()
        editing = false
    }
    LaunchedEffect(editing) {
        if (editing) { input.requestFocus(); keyboard?.show() }
    }
    Row(
        modifier
            .focusRequester(pill)
            .onFocusChanged { focused = it.hasFocus }
            .onKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (editing || !ok) return@onKeyEvent false
                if (e.type == KeyEventType.KeyUp) editing = true
                true
            }
            .focusable()
            .background(if (focused) pal.surfaceHigh else pal.surface, PillShape)
            .border(BorderStroke(2.dp, if (focused) pal.accent else pal.hairline), PillShape)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
        Box(Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.text, fontSize = 18.sp),
                cursorBrush = SolidColor(pal.accent),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    stopEditing()
                    onDone?.invoke() ?: focusManager.moveFocus(FocusDirection.Down)
                }),
                modifier = Modifier.fillMaxWidth()
                    .focusRequester(input)
                    // Reachable only through OK on the pill, so D-pad focus never opens the keyboard.
                    .focusProperties { canFocus = editing }
                    .onFocusChanged { if (!it.isFocused && editing) editing = false }
                    // On a TV the arrows move between controls, never the text cursor;
                    // Back (keyboard already hidden) returns to the pill.
                    .onPreviewKeyEvent { e ->
                        val dir = when (e.key) {
                            Key.DirectionLeft -> FocusDirection.Left; Key.DirectionRight -> FocusDirection.Right
                            Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down
                            else -> null
                        }
                        when {
                            dir != null -> {
                                if (e.type == KeyEventType.KeyDown) { stopEditing(); focusManager.moveFocus(dir) }
                                true
                            }
                            e.key == Key.Back -> {
                                if (e.type == KeyEventType.KeyUp) stopEditing()
                                true
                            }
                            else -> false
                        }
                    },
                decorationBox = { inner ->
                    if (value.isEmpty()) Text(placeholder, color = pal.muted, fontSize = 18.sp, fontFamily = Sans)
                    inner()
                },
            )
        }
    }
}
