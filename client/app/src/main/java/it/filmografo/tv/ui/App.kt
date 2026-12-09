package it.filmografo.tv.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabDefaults
import androidx.tv.material3.TabRow
import androidx.tv.material3.TabRowDefaults
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.R
import it.filmografo.tv.data.Card
import it.filmografo.tv.player.PlayerActivity

private data class Dest(val route: String, val label: String)

private val tabs = listOf(
    Dest("home", "Home"),
    Dest("movies", "Film"),
    Dest("shows", "Serie TV"),
    Dest("collections", "Collezioni"),
    Dest("lists", "Liste"),
    Dest("search", "Cerca"),
    Dest("settings", ""), // gear icon
)
private val tabRoutes = tabs.map { it.route }.toSet()

/** Navigation helpers shared by every screen. */
class Nav(private val nav: NavHostController, private val context: android.content.Context) {
    fun open(card: Card) = when (card.type) {
        "show" -> nav.navigate("show/${card.id}")
        else -> nav.navigate("item/${card.id}")
    }
    fun show(id: Long) = nav.navigate("show/$id")
    fun item(id: Long) = nav.navigate("item/$id")
    fun collection(id: String) = nav.navigate("collection/${android.net.Uri.encode(id)}")
    fun list(id: Long) = nav.navigate("list/$id")
    fun back() = nav.popBackStack()

    /** Start playback straight away (resume point, preferred version). */
    fun play(itemId: Long, fileId: Long? = null, fromStart: Boolean = false) {
        context.startActivity(Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_ITEM, itemId)
            fileId?.let { putExtra(PlayerActivity.EXTRA_FILE, it) }
            putExtra(PlayerActivity.EXTRA_FROM_START, fromStart)
        })
    }
}

@Composable
fun App() {
    FilmografoTheme {
        Box(Modifier.fillMaxSize().background(pal.bg)) { AppContent() }
    }
}

@Composable
private fun AppContent() {
    var configured by remember { mutableStateOf(Graph.prefs.configured) }
    if (!configured) {
        SetupScreen(onDone = { configured = true })
        return
    }
    val navController = rememberNavController()
    val context = LocalContext.current
    val nav = remember(navController) { Nav(navController, context) }
    val current = navController.currentBackStackEntryAsState().value?.destination?.route ?: "home"
    val onTab = current in tabRoutes

    fun go(route: String) {
        if (route != current) navController.navigate(route) {
            popUpTo("home") { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    // On a tab other than Home, Back returns Home; on Home it leaves the app.
    BackHandler(enabled = onTab && current != "home") { go("home") }

    // The bar floats over the content, so backdrops run all the way to the top of the screen.
    Box(Modifier.fillMaxSize()) {
        androidx.compose.runtime.CompositionLocalProvider(LocalTopInset provides if (onTab) 96.dp else 0.dp) {
            NavHost(navController, startDestination = "home") {
                composable("home") { HomeScreen(nav) }
                composable("movies") { MoviesScreen(nav) }
                composable("shows") { ShowsScreen(nav) }
                composable("collections") { CollectionsScreen(nav) }
                composable("collection/{id}") { CollectionScreen(nav, it.arguments?.getString("id").orEmpty()) }
                composable("lists") { ListsScreen(nav) }
                composable("list/{id}") { ListScreen(nav, it.arguments?.getString("id")?.toLongOrNull() ?: 1L) }
                composable("search") { SearchScreen(nav) }
                composable("settings") { SettingsScreen(onReset = { configured = false }) }
                composable("item/{id}") { DetailScreen(nav, it.arguments?.getString("id")!!.toLong()) }
                composable("show/{id}") { ShowScreen(nav, it.arguments?.getString("id")!!.toLong()) }
            }
        }
        if (onTab) TopBar(current, ::go)
    }
}

@Composable
private fun TopBar(current: String, go: (String) -> Unit) {
    val selected = tabs.indexOfFirst { it.route == current }.coerceAtLeast(0)
    Row(
        Modifier.fillMaxWidth()
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to pal.bg, 0.65f to pal.bg.copy(alpha = 0.95f), 1f to androidx.compose.ui.graphics.Color.Transparent))
            .padding(start = 56.dp, end = 56.dp, top = 26.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.size(34.dp))
        Spacer(Modifier.width(10.dp))
        Text("Filmografo", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp), color = pal.text)
        Spacer(Modifier.weight(1f))
        TabRow(
            selectedTabIndex = selected,
            modifier = Modifier
                .onFocusChanged { if (!it.hasFocus) TabBarFocus.browsing = false }
                // Down goes straight to the screen's first card (geometric search can't reach into grids).
                .onPreviewKeyEvent {
                    it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                        it.key == androidx.compose.ui.input.key.Key.DirectionDown && ContentFocus.enter()
                },
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            separator = { Spacer(Modifier.width(6.dp)) },
            indicator = { positions, rowFocused ->
                positions.getOrNull(selected)?.let {
                    TabRowDefaults.PillIndicator(
                        currentTabPosition = it, doesTabRowHaveFocus = rowFocused,
                        activeColor = pal.accent, inactiveColor = pal.surfaceHigh,
                    )
                }
            },
        ) {
            tabs.forEachIndexed { i, d ->
                Tab(
                    selected = i == selected,
                    onFocus = { if (d.route != current) { TabBarFocus.browsing = true; go(d.route) } },
                    onClick = { go(d.route) },
                    colors = TabDefaults.pillIndicatorTabColors(
                        contentColor = pal.text, inactiveContentColor = pal.muted,
                        selectedContentColor = pal.text, focusedContentColor = pal.onAccent,
                        focusedSelectedContentColor = pal.onAccent,
                    ),
                ) {
                    if (d.label.isEmpty()) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Impostazioni",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).size(20.dp))
                    } else {
                        Text(d.label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }
}
