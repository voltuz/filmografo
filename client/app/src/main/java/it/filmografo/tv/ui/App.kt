package it.filmografo.tv.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Icon
import androidx.tv.material3.NavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card
import it.filmografo.tv.player.PlayerActivity

private data class Dest(val route: String, val label: String, val icon: ImageVector)

private val destinations = listOf(
    Dest("home", "Home", Icons.Default.Home),
    Dest("movies", "Film", Icons.Default.Movie),
    Dest("shows", "Serie TV", Icons.Default.Tv),
    Dest("collections", "Collezioni", Icons.Default.Collections),
    Dest("lists", "Liste", Icons.AutoMirrored.Filled.List),
    Dest("search", "Cerca", Icons.Default.Search),
    Dest("settings", "Impostazioni", Icons.Default.Settings),
)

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
    var configured by remember { mutableStateOf(Graph.prefs.configured) }
    if (!configured) {
        SetupScreen(onDone = { configured = true })
        return
    }
    val navController = rememberNavController()
    val context = LocalContext.current
    val nav = remember(navController) { Nav(navController, context) }
    val current = navController.currentBackStackEntryAsState().value?.destination?.route

    NavigationDrawer(
        drawerContent = {
            Column(
                Modifier.fillMaxHeight().padding(12.dp).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp, androidx.compose.ui.Alignment.CenterVertically),
            ) {
                destinations.forEach { d ->
                    NavigationDrawerItem(
                        selected = current == d.route,
                        onClick = {
                            if (current != d.route) navController.navigate(d.route) {
                                popUpTo("home") { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        leadingContent = { Icon(d.icon, contentDescription = null) },
                    ) { Text(d.label) }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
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
    }
}

@Composable
fun ScreenTitle(text: String) {
    Text(text, style = androidx.tv.material3.MaterialTheme.typography.headlineMedium, color = Paper,
        modifier = Modifier.padding(start = 48.dp, top = 32.dp, bottom = 16.dp))
}

@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))
