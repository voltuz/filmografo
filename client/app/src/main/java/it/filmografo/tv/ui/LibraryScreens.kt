package it.filmografo.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card as CardData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PosterGrid(cards: List<CardData>, nav: Nav, header: @Composable () -> Unit = {}) {
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        header()
        if (cards.isEmpty()) {
            CenterText("Niente da mostrare.")
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            items(cards, key = { it.id }) { c ->
                PosterCard(c, { nav.open(c) }, focusRequester = if (c == cards.first()) first else null)
            }
        }
        RequestFocusOnce(first, cards.size)
    }
}

private val sorts = listOf("title" to "Titolo", "added" to "Aggiunti", "year" to "Anno", "rating" to "Voto")

@Composable
fun MoviesScreen(nav: Nav) {
    var sort by rememberSaveable { mutableStateOf("title") }
    val tick = rememberRefreshTick()
    Loaded(load(sort, tick) { Graph.api.movies(sort) }) { movies ->
        PosterGrid(movies, nav) {
            Row(Modifier.padding(start = 48.dp, top = 32.dp, bottom = 8.dp, end = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Film", style = MaterialTheme.typography.headlineMedium, color = Paper,
                    modifier = Modifier.padding(end = 24.dp))
                sorts.forEach { (key, label) ->
                    FilterChip(selected = sort == key, onClick = { sort = key }) { Text(label) }
                }
                Text("${movies.size} titoli", color = Muted, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            }
        }
    }
}

@Composable
fun ShowsScreen(nav: Nav) {
    val tick = rememberRefreshTick()
    Loaded(load(tick) { Graph.api.shows() }) { shows ->
        PosterGrid(shows, nav) { ScreenTitle("Serie TV") }
    }
}

@Composable
fun CollectionsScreen(nav: Nav) {
    Loaded(load(Unit) { Graph.api.collections() }) { cols ->
        val first = remember { FocusRequester() }
        Column(Modifier.fillMaxSize()) {
            ScreenTitle("Collezioni")
            LazyVerticalGrid(
                columns = GridCells.Adaptive(260.dp),
                contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(cols, key = { it.id }) { c ->
                    Column {
                        Card(
                            onClick = { nav.collection(c.id) },
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                                .let { if (c == cols.first()) it.then(Modifier.focusRequesterSafe(first)) else it },
                            shape = CardDefaults.shape(RoundedCornerShape(8.dp)),
                            border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Gold))),
                        ) {
                            Row(Modifier.fillMaxSize().background(Panel)) {
                                c.posters.take(4).forEach { p ->
                                    AsyncImage(model = img(p), contentDescription = null, contentScale = ContentScale.Crop,
                                        modifier = Modifier.weight(1f).fillMaxSize())
                                }
                            }
                        }
                        Text(c.title, color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp))
                        Text("${kindLabel(c.kind)} · ${c.count} film", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        RequestFocusOnce(first)
    }
}

private fun kindLabel(kind: String) = when (kind) {
    "director" -> "Regista"; "saga" -> "Saga"; "genre" -> "Genere"; "decade" -> "Decennio"
    "criterion" -> "Edizioni"; else -> kind
}

fun Modifier.focusRequesterSafe(fr: FocusRequester) = this.focusRequester(fr)

@Composable
fun CollectionScreen(nav: Nav, id: String) {
    val tick = rememberRefreshTick()
    val title = remember(id) { id.substringAfter(":").ifEmpty { "Criterion Collection" } }
    Loaded(load(id, tick) { Graph.api.collection(id) }) { cards ->
        PosterGrid(cards, nav) { ScreenTitle(if (id == "criterion") "Criterion Collection" else title) }
    }
}

@Composable
fun ListsScreen(nav: Nav) {
    val tick = rememberRefreshTick()
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    Loaded(load(tick, reload) { Graph.api.lists() }) { lists ->
        val first = remember { FocusRequester() }
        Column(Modifier.fillMaxSize().padding(bottom = 32.dp)) {
            ScreenTitle("Liste")
            Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                lists.forEach { l ->
                    Button(onClick = { nav.list(l.id) },
                        modifier = Modifier.width(420.dp).let { if (l == lists.first()) it.focusRequesterSafe(first) else it }) {
                        Text("${l.name}  ·  ${l.count}")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 16.dp)) {
                    TvTextField(newName, { newName = it }, "Nuova lista…", Modifier.width(300.dp))
                    Button(onClick = {
                        val n = newName.trim()
                        if (n.isNotEmpty()) scope.launch { runCatching { Graph.api.createList(n) }; newName = ""; reload++ }
                    }) { Text("Crea") }
                }
            }
        }
        RequestFocusOnce(first)
    }
}

@Composable
fun ListScreen(nav: Nav, id: Long) {
    val tick = rememberRefreshTick()
    val lists = load(Unit) { Graph.api.lists() }
    val name = (lists as? Load.Ok)?.value?.firstOrNull { it.id == id }?.name ?: "Lista"
    Loaded(load(id, tick) { Graph.api.list(id) }) { cards ->
        PosterGrid(cards, nav) { ScreenTitle(name) }
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CardData>>(emptyList()) }
    val field = remember { FocusRequester() }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        results = runCatching { Graph.api.search(query) }.getOrDefault(emptyList())
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Cerca")
        TvTextField(query, { query = it }, "Titolo, regista o attore", Modifier.padding(horizontal = 48.dp).width(560.dp)
            .focusRequesterSafe(field))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            items(results, key = { it.id }) { c -> PosterCard(c, { nav.open(c) }) }
        }
    }
    RequestFocusOnce(field)
}

/** Simple D-pad friendly text field (opens the on-screen keyboard on select). */
@Composable
fun TvTextField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
                password: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .background(if (focused) Paper.copy(alpha = 0.16f) else Panel, RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Paper),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Gold),
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(),
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = Muted)
                inner()
            },
        )
    }
}
