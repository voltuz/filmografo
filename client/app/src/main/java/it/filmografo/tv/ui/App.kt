package it.filmografo.tv.ui

import android.content.Intent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.State
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.collectAsState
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
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Updater
import it.filmografo.tv.R
import it.filmografo.tv.data.Card
import it.filmografo.tv.player.PlayerActivity

/** [label] is read at composition time, so the bar follows the app's language; null = gear icon. */
private data class Dest(val route: String, val label: (Strings) -> String?)

private val tabs = listOf(
    Dest("home") { it.tabHome },
    Dest("movies") { it.tabMovies },
    Dest("shows") { it.tabShows },
    Dest("collections") { it.tabCollections },
    Dest("lists") { it.tabLists },
    Dest("search") { it.tabSearch },
    Dest("settings") { null }, // gear icon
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
    fun person(id: Long?, name: String) = nav.navigate("person/${id ?: 0}/${android.net.Uri.encode(name)}")
    fun extras(itemId: Long) = nav.navigate("extras/$itemId")
    fun back() = nav.popBackStack()

    /** Play a bonus clip (resuming it unless [fromStart]). */
    fun playExtra(extraId: Long, fromStart: Boolean = false) {
        context.startActivity(Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_BONUS, extraId)
            putExtra(PlayerActivity.EXTRA_FROM_START, fromStart)
        })
    }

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

    // The bar keeps showing the last tab while it fades out over a detail page.
    var lastTab by remember { mutableStateOf("home") }
    if (onTab) lastTab = current

    fun isTab(r: String?) = r in tabRoutes
    // Between tabs: no animation (snappy). Into/out of a page: a short crossfade.
    val enter: androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.() -> EnterTransition = {
        if (isTab(initialState.destination.route) && isTab(targetState.destination.route)) EnterTransition.None
        else fadeIn(tween(200))
    }
    val exit: androidx.compose.animation.AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.() -> ExitTransition = {
        if (isTab(initialState.destination.route) && isTab(targetState.destination.route)) ExitTransition.None
        else fadeOut(tween(150))
    }

    // The bar floats over the content, so backdrops run all the way to the top of the screen.
    Box(Modifier.fillMaxSize()) {
        NavHost(navController, startDestination = "home",
            enterTransition = enter, exitTransition = exit, popEnterTransition = enter, popExitTransition = exit) {
            // Tab screens leave room for the bar; the padding belongs to the screen, so it never changes
            // while the screen animates out (that change made the grid jump when opening a film).
            tab("home") { HomeScreen(nav) }
            tab("movies") { MoviesScreen(nav) }
            tab("shows") { ShowsScreen(nav) }
            tab("collections") { CollectionsScreen(nav) }
            tab("lists") { ListsScreen(nav) }
            tab("search") { SearchScreen(nav) }
            tab("settings") { SettingsScreen(onReset = { configured = false }, onSpeedTest = { navController.navigate("speedtest") }) }
            composable("speedtest") { SpeedTestScreen() }
            composable("collection/{id}") { CollectionScreen(nav, it.arguments?.getString("id").orEmpty()) }
            composable("list/{id}") { ListScreen(nav, it.arguments?.getString("id")?.toLongOrNull() ?: 1L) }
            composable("item/{id}") { DetailScreen(nav, it.arguments?.getString("id")!!.toLong()) }
            composable("show/{id}") { ShowScreen(nav, it.arguments?.getString("id")!!.toLong()) }
            composable("extras/{id}") { ExtrasScreen(nav, it.arguments?.getString("id")!!.toLong()) }
            composable("person/{id}/{name}") {
                PersonScreen(nav, it.arguments?.getString("id")?.toLongOrNull()?.takeIf { id -> id > 0 },
                    it.arguments?.getString("name").orEmpty())
            }
        }
        androidx.compose.animation.AnimatedVisibility(onTab, enter = fadeIn(tween(200)), exit = fadeOut(tween(150))) {
            TopBar(lastTab, ::go)
        }
        RefreshNotice()
    }
    UpdatePopup()
}

private fun androidx.navigation.NavGraphBuilder.tab(route: String, content: @Composable () -> Unit) {
    composable(route) {
        androidx.compose.runtime.CompositionLocalProvider(LocalTopInset provides 96.dp) { content() }
    }
}

@Composable
private fun TopBar(current: String, go: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val tabRequesters = remember { List(tabs.size) { FocusRequester() } }
    val pill = remember { TabPill() }
    // Walking along the bar moves the pill at once but only opens a screen once you stop for a moment,
    // so passing over Film/Serie TV/… doesn't build each of those screens.
    var pending by remember { mutableStateOf<String?>(null) }
    var pendingJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(current) { if (pending == current) pending = null }
    val selected = tabs.indexOfFirst { it.route == (pending ?: current) }.coerceAtLeast(0)
    val update by Updater.state.collectAsState()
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
        // Entering the bar (Up from a page) always lands on the current tab, not the nearest one:
        // landing on Home used to switch to Home.
        Box(Modifier.focusProperties { onEnter = { tabRequesters[selected].requestFocus() } }.focusGroup()) {
        TabRow(
            selectedTabIndex = selected,
            modifier = Modifier
                .onFocusChanged { if (!it.hasFocus) TabBarFocus.browsing = false }
                // Down goes straight to the screen's first card (geometric search can't reach into grids).
                .onPreviewKeyEvent {
                    if (it.type != androidx.compose.ui.input.key.KeyEventType.KeyDown ||
                        it.key != androidx.compose.ui.input.key.Key.DirectionDown) return@onPreviewKeyEvent false
                    val target = pending
                    if (target != null && target != current) {
                        // Down while a tab switch is pending: open it now and let it take focus.
                        pendingJob?.cancel()
                        TabBarFocus.browsing = false
                        go(target)
                        true
                    } else ContentFocus.enter()
                },
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            separator = { Spacer(Modifier.width(6.dp)) },
            indicator = { positions, rowFocused ->
                positions.getOrNull(selected)?.let { TabPillIndicator(it, rowFocused, pill) }
            },
        ) {
            tabs.forEachIndexed { i, d ->
                Tab(
                    selected = i == selected,
                    modifier = Modifier.focusRequester(tabRequesters[i]),
                    onFocus = {
                        if (d.route != (pending ?: current)) {
                            TabBarFocus.browsing = true
                            pending = d.route
                            pendingJob?.cancel()
                            pendingJob = scope.launch { delay(250); go(d.route) }
                        }
                    },
                    onClick = { pendingJob?.cancel(); pending = null; go(d.route) },
                    // Focused text stays light here: the dark-on-orange part is drawn by OnPill, under the pill only.
                    colors = TabDefaults.pillIndicatorTabColors(
                        contentColor = pal.text, inactiveContentColor = pal.muted,
                        selectedContentColor = pal.text, focusedContentColor = pal.text,
                        focusedSelectedContentColor = pal.text,
                    ),
                ) {
                    OnPill(pill, pal.onAccent) {
                    val label = d.label(Lang.s)
                    if (label == null) {
                        Box {
                            Icon(Icons.Outlined.Settings, contentDescription = Lang.s.settings,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).size(20.dp))
                            // An update is waiting (see UpdatePopup / Settings → Updates).
                            if (update.release != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 9.dp)
                                .size(8.dp).background(pal.accent, androidx.compose.foundation.shape.CircleShape))
                        }
                    } else {
                        Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    }
                }
            }
        }
        }
    }
}

/**
 * The tab bar's pill as it is this frame, so the labels can turn dark exactly where it covers them
 * and the colour change slides with the pill instead of jumping from one tab to the next.
 */
private class TabPill {
    /** The pill's own box (live: always where it was last placed). */
    var coords: LayoutCoordinates? = null
    /** Read while drawing so the labels redraw on every frame the pill moves or lights up. */
    var motion by mutableStateOf<List<State<*>>>(emptyList())
    /** 0 = resting grey pill (bar not focused), 1 = orange pill (bar focused). */
    var lit by mutableStateOf<State<Float>?>(null)
}

/** TabRowDefaults.PillIndicator, same look and motion, that also tells [pill] where it is. */
@Composable
private fun TabPillIndicator(pos: DpRect, rowFocused: Boolean, pill: TabPill) {
    val width = animateDpAsState(pos.right - pos.left, label = "pill.width")
    val left = animateDpAsState(pos.left, label = "pill.left")
    val lit = animateFloatAsState(if (rowFocused) 1f else 0f, label = "pill.lit")
    val motion = remember(width, left) { listOf(width, left) }
    pill.motion = motion
    pill.lit = lit
    val top = pos.top
    val rest = pal.surfaceHigh; val active = pal.accent
    Box(
        Modifier.fillMaxWidth()
            .wrapContentSize(Alignment.BottomStart)
            .offset { IntOffset(left.value.roundToPx(), top.roundToPx()) }
            .width(width.value)
            .height(pos.bottom - pos.top)
            .drawBehind {
                drawRoundRect(lerp(rest, active, lit.value), cornerRadius = CornerRadius(size.height / 2))
            }
            .onPlaced { pill.coords = it }
            .zIndex(-1f)
    )
}

/** Draws [content] as is, except under the lit pill, where it is drawn in [onPill]. */
@Composable
private fun OnPill(pill: TabPill, onPill: Color, content: @Composable () -> Unit) {
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.onPlaced { here[0] = it }.drawWithContent {
            pill.motion.forEach { it.value } // redraw as the pill moves
            val lit = pill.lit?.value ?: 0f
            val me = here[0]; val p = pill.coords
            val r = if (me != null && p != null && me.isAttached && p.isAttached)
                me.localBoundingBoxOf(p, clipBounds = false) else null
            if (lit <= 0f || r == null || !r.overlaps(Rect(Offset.Zero, size))) { drawContent(); return@drawWithContent }
            val shape = Path().apply { addRoundRect(RoundRect(r, CornerRadius(r.height / 2))) }
            clipPath(shape, ClipOp.Difference) { this@drawWithContent.drawContent() }
            clipPath(shape) {
                // Repaint the label's own pixels only (SrcAtop in a layer), fading in with the pill's colour.
                drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint())
                this@drawWithContent.drawContent()
                drawRect(onPill.copy(alpha = lit), blendMode = BlendMode.SrcAtop)
                drawContext.canvas.restore()
            }
        },
    ) { content() }
}
