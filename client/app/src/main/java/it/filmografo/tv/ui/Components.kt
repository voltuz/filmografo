package it.filmografo.tv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.PlaybackSync
import it.filmografo.tv.data.Card as CardData

// ---------------------------------------------------------------- data loading helpers

/** Increments every time the screen comes back to the foreground (e.g. after the player). */
@Composable
fun rememberRefreshTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val error: Throwable) : Load<Nothing>
}

/** Last value per cache key: screens reopen instantly and refresh in the background. */
private val loadCache = java.util.concurrent.ConcurrentHashMap<String, Any>()

/**
 * Loads data when a key changes; keeps showing the previous value while reloading.
 * With [cacheKey], the first frame already shows the last known value (stale-while-revalidate),
 * so switching tabs or reopening a film doesn't flash the loading dots.
 */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> load(vararg keys: Any?, cacheKey: String? = null, block: suspend () -> T): Load<T> {
    val cached = cacheKey?.let { loadCache[it] as T? }
    val state = produceState<Load<T>>(cached?.let { Load.Ok(it) } ?: Load.Loading, *keys, cacheKey) {
        if (value !is Load.Ok) cacheKey?.let { k -> (loadCache[k] as T?)?.let { value = Load.Ok(it) } }
        value = try {
            PlaybackSync.settle()
            val v = block()
            if (cacheKey != null && v != null) loadCache[cacheKey] = v
            Load.Ok(v)
        } catch (e: Exception) {
            if (value is Load.Ok) value else Load.Err(e)
        }
    }
    return state.value
}

@Composable
fun <T> Loaded(state: Load<T>, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingDots() }
        is Load.Err -> CenterText(Lang.s.serverUnreachable(state.error.message ?: ""))
        is Load.Ok -> content(state.value)
    }
}

@Composable
fun CenterText(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = pal.muted, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun LoadingDots(modifier: Modifier = Modifier, color: Color = pal.accent) {
    val t = rememberInfiniteTransition(label = "dots")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(600, delayMillis = i * 180), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(10.dp).alpha(a).clip(CircleShape).background(color))
        }
    }
}

/** Set while the user walks along the top tabs: screens opened that way must not pull focus down. */
object TabBarFocus {
    var browsing by androidx.compose.runtime.mutableStateOf(false)
}

/** Height of the floating top bar; top-level screens pad their content by this much. */
val LocalTopInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** Where Down from the tab bar should land on the current screen (its first card / main button). */
object ContentFocus {
    var requester: FocusRequester? = null
    var fallback: FocusRequester? = null

    /** True if focus moved into the content (tries the remembered card, then the first one). */
    fun enter(): Boolean = tryFocus(requester) || tryFocus(fallback)
}

/** requestFocus() returns false (no exception) when its target isn't on screen; treat both as failure. */
fun tryFocus(fr: FocusRequester?): Boolean = fr != null && runCatching { fr.requestFocus() }.getOrDefault(false)

@Composable
fun RequestFocusOnce(fr: FocusRequester, key: Any? = Unit, fallback: FocusRequester? = null) {
    androidx.compose.runtime.DisposableEffect(fr, fallback) {
        ContentFocus.requester = fr
        ContentFocus.fallback = fallback
        onDispose {
            if (ContentFocus.requester === fr) { ContentFocus.requester = null; ContentFocus.fallback = null }
        }
    }
    LaunchedEffect(key) {
        if (!TabBarFocus.browsing && !tryFocus(fr)) tryFocus(fallback)
    }
}

/** Remembers which card had focus, so coming back to a screen lands on it again. */
class FocusMemory(initial: Long) {
    var id by androidx.compose.runtime.mutableLongStateOf(initial)
    val restore = FocusRequester()
    val first = FocusRequester()

    /** Requester for a card: the remembered one, or the first card when nothing is remembered yet. */
    fun requesterFor(key: Long, isFirst: Boolean): FocusRequester? = when {
        key == id -> restore
        isFirst -> first
        else -> null
    }

    val remembered get() = id != NONE

    companion object {
        /** Keys can be negative (Home packs a row hash into the high bits), so "nothing" needs its own value. */
        const val NONE = Long.MIN_VALUE
    }
}

@Composable
fun rememberFocusMemory(): FocusMemory {
    var saved by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableLongStateOf(FocusMemory.NONE) }
    val memory = remember { FocusMemory(saved) }
    LaunchedEffect(memory.id) { saved = memory.id }
    return memory
}

/** Focus the remembered card if there is one, else the first. */
@Composable
fun RestoreFocus(memory: FocusMemory, key: Any? = Unit) {
    if (memory.remembered) RequestFocusOnce(memory.restore, key, fallback = memory.first)
    else RequestFocusOnce(memory.first, key)
}

fun img(path: String?): String? = Graph.api.url(path)

/**
 * Compose on TV scrolls the focused element to a fixed pivot (~30 % from the top) even when the whole
 * page fits. Detail-style pages use this instead: scroll only as much as needed to show what's focused.
 *
 * [top] is the strip hidden under the floating tab bar: an element there doesn't count as visible.
 * With the page's [page] state it also snaps to the ends: whatever fits on the first screen scrolls the
 * page right back to the top (so the title above the first control shows again), and whatever fits on the
 * last screen scrolls it to the very end (so the last button isn't left against the edge).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private class MinimalScroll(
    private val page: androidx.compose.foundation.ScrollState?,
    private val top: Float,
    /** Room kept between a focused element and the bottom edge, so its lift and glow aren't cut. */
    private val bottom: Float,
) : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        val end = containerSize - bottom
        if (page != null) {
            val scrolled = page.value.toFloat()
            if (scrolled + trailing <= end) return -scrolled
            val toEnd = page.maxValue - scrolled
            if (offset - toEnd >= top) return toEnd
        }
        return when {
            offset >= top && trailing <= end -> 0f
            offset < top && trailing > end -> 0f
            kotlin.math.abs(offset - top) < kotlin.math.abs(trailing - end) -> offset - top
            else -> trailing - end
        }
    }
}

/** The bring-into-view rule that was in force before a page replaced it with its own vertical one. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val LocalRowScrollSpec =
    androidx.compose.runtime.compositionLocalOf<androidx.compose.foundation.gestures.BringIntoViewSpec?> { null }

/**
 * Gives [content] a vertical bring-into-view rule. The rule is a CompositionLocal, so it would also drive every
 * horizontal row inside: those wrap themselves in [RowScrolling] to get the normal one back.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun VerticalScrolling(spec: androidx.compose.foundation.gestures.BringIntoViewSpec, content: @Composable () -> Unit) {
    val outer = LocalRowScrollSpec.current ?: androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec,
        LocalRowScrollSpec provides outer, content = content)
}

/** For a horizontal row inside a [VerticalScrolling] page: scroll it with the normal rule, not the page's. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RowScrolling(content: @Composable () -> Unit) {
    val outer = LocalRowScrollSpec.current
    if (outer == null) content()
    else androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides outer, content = content)
}

/** Room for a focused element's lift and glow at the edges of a page. */
val GlowMargin = 20.dp

/** Pass the ScrollState of a verticalScroll page to get the snap-to-ends behaviour (see [MinimalScroll]). */
@Composable
fun MinimalScrolling(page: androidx.compose.foundation.ScrollState? = null, content: @Composable () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val top = with(density) { (LocalTopInset.current + GlowMargin).toPx() }
    val bottom = with(density) { GlowMargin.toPx() }
    val spec = remember(page, top, bottom) { MinimalScroll(page, top, bottom) }
    VerticalScrolling(spec, content)
}

/**
 * Lets a row inside a page padded by [by] on each side reach the screen edges; give the row the same [by] as
 * horizontal contentPadding, so it starts where it did but its first and last items have room to lift and glow.
 */
fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * extra else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(placeable.width - 2 * extra, placeable.height) { placeable.place(-extra, 0) }
}

// ---------------------------------------------------------------- shapes & focus style

val CardShape = RoundedCornerShape(14.dp)
val PillShape = RoundedCornerShape(50)

private fun Modifier.optFocus(fr: FocusRequester?) = if (fr != null) focusRequester(fr) else this

/**
 * For rows of cards: Left/Right never leave the container (otherwise the last card of a row jumps up to the tab
 * bar), and coming in from above or below follows [entry]. The rules must sit directly on their own focus group to
 * take effect.
 */
fun Modifier.rowFocus(entry: RowEntry? = null): Modifier = this
    .focusProperties {
        onExit = {
            if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) {
                cancelFocusChange()
            }
        }
        onEnter = { if (entry != null && requestedFocusDirection.isVertical()) entry.enter() }
    }
    .focusGroup()

/** For a row of buttons or choices (not a lazy row of cards): coming in from above or below follows [entry]. */
fun Modifier.rowEntry(entry: RowEntry): Modifier = this
    .focusProperties { onEnter = { if (requestedFocusDirection.isVertical()) entry.enter() } }
    .focusGroup()

private fun FocusDirection.isVertical() = this == FocusDirection.Up || this == FocusDirection.Down

/**
 * Where focus lands when it comes into a row from above or below. Left to the focus search, it goes to whatever
 * sits nearest the element it came from, which can be far along the row: Down from Home's Aggiorna (top right)
 * picked the last card on screen in "Continua a guardare", and Down from a full-width setting picked the last pill
 * of the choices under it. With an entry it lands on [preferred] (in a row of choices, the selected one), else on
 * the item you were last on in the row, if it is still on screen, else on the first item on screen.
 *
 * Each item carries [item] with its key; for a lazy row, the same key as the row's own items, and pass its [list].
 * Keys must be saveable (Long, Int, String...): see [rememberRowEntry].
 */
class RowEntry(
    private val list: androidx.compose.foundation.lazy.LazyListState?,
    private val saved: androidx.compose.runtime.MutableState<Any?>,
) {
    private val requesters = HashMap<Any, FocusRequester>()
    private var last: Any?
        get() = saved.value
        set(v) { saved.value = v }
    /** Key of the item to land on whatever happened before, if it is there (the selected choice). */
    var preferred: Any? = null

    fun item(key: Any): Modifier = Modifier.focusRequester(requesters.getOrPut(key) { FocusRequester() })
        .onFocusChanged { if (it.hasFocus) last = key }

    /** Called on entering the row: true if it moved focus to the item it chose. */
    fun enter(): Boolean {
        preferred?.let { if (tryFocus(requesters[it])) return true }
        val info = list?.layoutInfo
        last?.let { k ->
            if ((info == null || info.visibleItemsInfo.any { it.key == k }) && tryFocus(requesters[k])) return true
        }
        if (info == null) return false
        // First item whose start is on screen (the row's padding is on screen too).
        val first = info.visibleItemsInfo.firstOrNull { it.offset >= info.viewportStartOffset }
            ?: info.visibleItemsInfo.firstOrNull()
        return tryFocus(first?.let { requesters[it.key] })
    }
}

/**
 * The item you were last on is saved state: Home's rows leave the list's composition when the hero grows back
 * (Up to the first row pushes the second off screen), and a plain remember forgot it while the row kept its scroll.
 */
@Composable
fun rememberRowEntry(list: androidx.compose.foundation.lazy.LazyListState? = null): RowEntry {
    val saved = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<Any?>(null) }
    return remember(list, saved) { RowEntry(list, saved) }
}

/**
 * Down from a grid's header (sort buttons, Aggiorna, the search field) lands on the card you were last on if it is
 * on screen, else on the first card: the focus search took the card nearest the button, so Down from Aggiorna at
 * the top right went to the last card of the first row. [target] gives the requester; null or not on screen = the
 * usual search.
 */
fun Modifier.downInto(target: () -> FocusRequester?): Modifier = onPreviewKeyEvent { e ->
    e.key == Key.DirectionDown && e.type == KeyEventType.KeyDown && tryFocus(target())
}

/** Up from the controls under a grid (Liste: new list) back to the card you were last on, if it is on screen. */
fun Modifier.upInto(target: () -> FocusRequester?): Modifier = onPreviewKeyEvent { e ->
    e.key == Key.DirectionUp && e.type == KeyEventType.KeyDown && tryFocus(target())
}

/**
 * The card to enter [grid] on: the remembered one if it is on screen, else (with [orFirst]) the first card.
 * [keyOf] turns the grid's item keys into the memory's keys.
 */
fun FocusMemory.entryIn(
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    orFirst: Boolean = true,
    keyOf: (Any) -> Long? = { it as? Long },
): FocusRequester? {
    val onScreen = remembered && grid.layoutInfo.visibleItemsInfo.any { keyOf(it.key) == id }
    return if (onScreen) restore else if (orFirst) first else null
}

/** A focusable tile in the house style: gentle lift, accent ring and warm glow when focused. */
@Composable
fun Tile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = CardShape,
    focusedScale: Float = 1.06f,
    container: Color = pal.surface,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = container, focusedContainerColor = container,
            pressedContainerColor = container),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, pal.accent), shape = shape)),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(pal.accent.copy(alpha = 0.45f), 18.dp)),
        content = content,
    )
}

/** Rounded pill button. `primary` = filled accent; otherwise a quiet tonal pill that lights up on focus. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    selected: Boolean = false,
    trailingIcon: ImageVector? = null,
    /** Labels this button can switch between (Play / Pause): it is always as wide as the widest, so it never resizes. */
    sizeFor: List<String> = emptyList(),
) {
    val base = if (primary) pal.accent else if (selected) pal.accentSoft else pal.surfaceHigh
    val onBase = if (primary) pal.onAccent else pal.text
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(PillShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = base, contentColor = onBase,
            focusedContainerColor = if (primary) pal.text else pal.accent,
            focusedContentColor = if (primary) pal.bg else pal.onAccent,
            pressedContainerColor = pal.accent, pressedContentColor = pal.onAccent,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(pal.accent.copy(alpha = 0.35f), 12.dp)),
    ) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            if (sizeFor.isEmpty()) Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            else Box(contentAlignment = Alignment.Center) {
                // Invisible copies of every label set the width; the current one is drawn centred on top.
                sizeFor.forEach { Text(it, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.alpha(0f)) }
                Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            if (trailingIcon != null) {
                Spacer(Modifier.width(6.dp))
                Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- cards

/** Poster (2:3) with title and year underneath. */
@Composable
fun PosterCard(
    card: CardData,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 156.dp,
    focusRequester: FocusRequester? = null,
    onFocus: (CardData) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    Column(modifier.width(width)) {
        Tile(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3f).optFocus(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocus(card) }, onLongClick = onLongClick) {
            if (card.poster != null) {
                AsyncImage(img(card.poster), card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(card.title, modifier = Modifier.align(Alignment.Center).padding(14.dp),
                    style = MaterialTheme.typography.titleLarge, color = pal.text)
            }
            CardOverlays(card)
        }
        Spacer(Modifier.height(10.dp))
        Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = Sans, color = pal.text)
        val sub = listOfNotNull(card.year?.toString(), card.episodeCount?.let { Lang.s.episodes(it) }).joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, maxLines = 1, fontSize = 12.sp, fontFamily = Sans, color = pal.muted)
    }
}

/** Wide (16:9) card for episodes and "continue watching": text sits inside a soft bottom gradient. */
@Composable
fun WideCard(
    card: CardData,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 300.dp,
    focusRequester: FocusRequester? = null,
    showShowTitle: Boolean = true,
    onFocus: (CardData) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    Tile(onClick, modifier.width(width).aspectRatio(16f / 9f).optFocus(focusRequester)
        .onFocusChanged { if (it.isFocused) onFocus(card) }, focusedScale = 1.05f, onLongClick = onLongClick) {
        val image = card.still ?: card.backdrop ?: card.poster
        if (image != null) {
            AsyncImage(img(image), card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to pal.bg.copy(alpha = 0.92f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
            val title = if (card.isEpisode && showShowTitle) card.showTitle ?: card.title else card.title
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = pal.text,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp))
            val sub = wideSubtitle(card, showShowTitle)
            if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                fontFamily = Sans, color = pal.text.copy(alpha = 0.75f))
            if (card.progress > 0f && !card.watched) {
                Spacer(Modifier.height(8.dp))
                ProgressLine(card.progress)
            }
        }
        if (card.watched) WatchedDot(Modifier.align(Alignment.TopEnd))
    }
}

private fun wideSubtitle(card: CardData, showShowTitle: Boolean): String {
    val parts = mutableListOf<String>()
    if (card.isEpisode) parts += if (showShowTitle) "${card.episodeCode} · ${card.title}" else card.episodeCode
    else card.year?.let { parts += it.toString() }
    val total = (card.runtimeMin ?: 0) * 60_000L
    if (card.progress > 0f && !card.watched && total > 0) {
        val left = ((total * (1 - card.progress)) / 60_000).toInt().coerceAtLeast(1)
        parts += Lang.s.minutesLeft(left)
    } else if (!showShowTitle && card.runtimeMin != null) parts += Lang.s.minutes(card.runtimeMin)
    return parts.joinToString(" · ")
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(PillShape).background(pal.text.copy(alpha = 0.22f))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).clip(PillShape).background(pal.accent))
    }
}

@Composable
private fun WatchedDot(modifier: Modifier = Modifier) {
    Box(modifier.padding(8.dp).size(24.dp).clip(CircleShape).background(pal.watched), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Check, contentDescription = Lang.s.watched, tint = pal.bg, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun BoxScope.CardOverlays(card: CardData) {
    if (card.watched) WatchedDot(Modifier.align(Alignment.TopEnd))
    if (card.progress > 0f && !card.watched) {
        ProgressLine(card.progress, Modifier.align(Alignment.BottomCenter).padding(10.dp))
    }
}

@Composable
fun Badges(badges: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        badges.forEach { b ->
            val special = b.startsWith("DV") || b == "Atmos" || b == "DTS:X" || b.startsWith("HDR")
            Box(
                Modifier.clip(PillShape)
                    .background(if (special) pal.accentSoft else pal.text.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(b, fontSize = 11.sp, fontFamily = Sans, fontWeight = FontWeight.Bold,
                    color = if (special) pal.accent else pal.text.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = pal.text, modifier = modifier)
}

/** A titled horizontal row of cards. */
@Composable
fun MediaRow(
    title: String,
    items: List<CardData>,
    wide: Boolean = false,
    firstFocus: FocusRequester? = null,
    focusFor: ((CardData, Boolean) -> FocusRequester?)? = null,
    onFocus: (CardData) -> Unit = {},
    /** Holding OK on a card; null = nothing (the card is just clicked). */
    onLongClick: ((CardData) -> Unit)? = null,
    posterWidth: Dp = 156.dp,
    onClick: (CardData) -> Unit,
) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val entry = rememberRowEntry(list)
    Column(Modifier.fillMaxWidth()) {
        // Fixed height: Home places every focused card the same distance under its row's title (RowTitleBand).
        Box(Modifier.height(RowTitleHeight).padding(start = 56.dp), contentAlignment = Alignment.BottomStart) {
            SectionTitle(title, Modifier.padding(bottom = 4.dp))
        }
        RowScrolling { LazyRow(
            state = list,
            modifier = Modifier.rowFocus(entry),
            contentPadding = PaddingValues(horizontal = 56.dp, vertical = RowGlowPadding),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(items, key = { it.id }) { c ->
                val fr = focusFor?.invoke(c, c == items.first()) ?: if (c == items.first()) firstFocus else null
                val long = onLongClick?.let { { it(c) } }
                if (wide || c.isEpisode) WideCard(c, { onClick(c) }, entry.item(c.id), focusRequester = fr, onFocus = onFocus, onLongClick = long)
                else PosterCard(c, { onClick(c) }, entry.item(c.id), width = posterWidth, focusRequester = fr, onFocus = onFocus, onLongClick = long)
            }
        } }
    }
}

/** A [MediaRow]'s title band, and the space above and below its cards for their lift and glow. */
val RowTitleHeight = 40.dp
val RowGlowPadding = 18.dp
/** Distance from the top of a [MediaRow] to the top of its cards. */
val RowTitleBand = RowTitleHeight + RowGlowPadding

/** Full-bleed backdrop that melts into the background on the left and at the bottom. */
@Composable
fun Backdrop(path: String?, modifier: Modifier = Modifier, strength: Float = 1f) {
    Box(modifier.fillMaxSize()) {
        if (path != null) {
            AsyncImage(img(path), null, contentScale = ContentScale.Crop, alignment = Alignment.TopEnd,
                modifier = Modifier.fillMaxSize().alpha(0.85f))
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to pal.bg, 0.38f to pal.bg.copy(alpha = 0.88f * strength), 0.75f to pal.bg.copy(alpha = 0.2f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to pal.bg.copy(alpha = 0.35f), 0.25f to Color.Transparent, 0.55f to Color.Transparent, 1f to pal.bg)))
    }
}

@Composable
fun MetaLine(parts: List<String?>, modifier: Modifier = Modifier) {
    val text = parts.filterNot { it.isNullOrBlank() }.joinToString("   ·   ")
    if (text.isNotEmpty()) Text(text, color = pal.text.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyLarge, modifier = modifier)
}

@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 56.dp, end = 56.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineLarge, color = pal.text, modifier = Modifier.padding(end = 16.dp))
        trailing()
    }
}

// ---------------------------------------------------------------- formatting

fun formatTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun formatRuntime(min: Int?): String? =
    min?.takeIf { it > 0 }?.let { if (it >= 60) Lang.s.hoursMinutes(it / 60, it % 60) else Lang.s.minutes(it) }

/** Language names (Italian, English) by ISO 639-1 / 639-2 code; every alias of a language shares one entry. */
val LANG_NAMES: Map<String, Pair<String, String>> = listOf(
    lang("Italiano", "Italian", "ita", "it"),
    lang("Inglese", "English", "eng", "en"),
    lang("Francese", "French", "fre", "fra", "fr"),
    lang("Tedesco", "German", "ger", "deu", "de"),
    lang("Spagnolo", "Spanish", "spa", "es"),
    lang("Giapponese", "Japanese", "jpn", "ja"),
    lang("Coreano", "Korean", "kor", "ko"),
    lang("Russo", "Russian", "rus", "ru"),
    lang("Norvegese", "Norwegian", "nor", "no", "nb", "nob", "nno"),
    lang("Cinese", "Chinese", "chi", "zho", "zh"),
    lang("Portoghese", "Portuguese", "por", "pt"),
    lang("Olandese", "Dutch", "dut", "nl"),
    lang("Svedese", "Swedish", "swe", "sv"),
    lang("Danese", "Danish", "dan", "da"),
    lang("Finlandese", "Finnish", "fin", "fi"),
    lang("Polacco", "Polish", "pol", "pl"),
    lang("Ceco", "Czech", "cze", "ces", "cs"),
    lang("Greco", "Greek", "gre", "ell", "el"),
    lang("Ungherese", "Hungarian", "hun", "hu"),
    lang("Arabo", "Arabic", "ara", "ar"),
    lang("Hindi", "Hindi", "hin", "hi"),
    lang("Bulgaro", "Bulgarian", "bul", "bg"),
    lang("Croato", "Croatian", "hrv", "hr"),
    lang("Estone", "Estonian", "est", "et"),
    lang("Turco", "Turkish", "tur", "tr"),
    lang("Ebraico", "Hebrew", "heb", "he"),
    lang("Islandese", "Icelandic", "ice", "isl", "is"),
    lang("Indonesiano", "Indonesian", "ind", "id"),
    lang("Lettone", "Latvian", "lav", "lv"),
    lang("Lituano", "Lithuanian", "lit", "lt"),
    lang("Sloveno", "Slovenian", "slv", "sl"),
    lang("Rumeno", "Romanian", "rum", "ron", "ro"),
    lang("Thailandese", "Thai", "tha", "th"),
    lang("Vietnamita", "Vietnamese", "vie", "vi"),
    lang("Ucraino", "Ukrainian", "ukr", "uk"),
    lang("Slovacco", "Slovak", "slo", "slk", "sk"),
    lang("Malese", "Malay", "may", "msa", "ms"),
    lang("Catalano", "Catalan", "cat", "ca"),
    lang("Serbo", "Serbian", "srp", "sr"),
    lang("Persiano", "Persian", "per", "fas", "fa"),
    lang("Tamil", "Tamil", "tam", "ta"),
    lang("Telugu", "Telugu", "tel", "te"),
    lang("Filippino", "Filipino", "fil", "tgl"),
).flatten().toMap()

private fun lang(italian: String, english: String, vararg codes: String) = codes.map { it to (italian to english) }

/** The language's name in the app's language; unknown codes are shown as they are, in capitals. */
fun langName(code: String?): String {
    if (code == null) return Lang.s.unknownLanguage
    val names = LANG_NAMES[code.lowercase()] ?: return code.uppercase()
    return if (Lang.code == "en") names.second else names.first
}
