package it.filmografo.tv.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.data.Card
import it.filmografo.tv.ui.CardShape
import it.filmografo.tv.ui.Lang
import it.filmografo.tv.ui.LoadingDots
import it.filmografo.tv.ui.PillButton
import it.filmografo.tv.ui.PillShape
import it.filmografo.tv.ui.Sans
import it.filmografo.tv.ui.Tile
import it.filmografo.tv.ui.formatTime
import it.filmografo.tv.ui.img
import it.filmografo.tv.ui.pal
import it.filmografo.tv.ui.tryFocus

/** One choice in the audio / subtitle panel. */
data class TrackOption(val title: String, val detail: String?, val selected: Boolean, val apply: () -> Unit)

/** State the Compose overlay reads; PlayerActivity writes it. */
class PlayerUi {
    var title by mutableStateOf("")
    var subtitle by mutableStateOf("")
    var backdrop by mutableStateOf<String?>(null)
    var loading by mutableStateOf(true)
    /**
     * Plain black instead of the loading screen while the TV may still change refresh rate: the switch blanks the
     * TV, and the loading screen showing on both sides of it looked like two starts.
     */
    var veiled by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var showStats by mutableStateOf(false)
    var stats by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var upNext by mutableStateOf<Card?>(null)
    var countdown by mutableIntStateOf(0)

    var controls by mutableStateOf(false)
    /** Left/Right on the bare film: only the timeline shows (selected), no title or buttons. */
    var timelineOnly by mutableStateOf(false)
    /** Bumped every time the controls open, so focus is placed again even if they were still fading out. */
    var shownCount by mutableIntStateOf(0)
    var controlsShownAt by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var buffered by mutableFloatStateOf(0f)

    /** "audio" or "subs" while the side panel is open. */
    var sheet by mutableStateOf<String?>(null)
    /** The panel that was open last: focus returns to its button when it closes. */
    var lastSheet by mutableStateOf<String?>(null)
    var options by mutableStateOf<List<TrackOption>>(emptyList())
    /** Replaces the panel's title (online subtitle search). */
    var sheetTitle by mutableStateOf<String?>(null)
    /** Bumped when the panel shows a different list (search, results): focus goes to it again. */
    var sheetPage by mutableIntStateOf(0)
    /** Row of the panel to focus when it shows a new list; -1 = the selected row, else the first. */
    var sheetFocus by mutableIntStateOf(-1)

    /** Subtitle delay of the current file, ms (positive = later). */
    var subDelayMs by mutableLongStateOf(0L)
    /** Audio delay of the current file, ms (positive = audio later). */
    var audioDelayMs by mutableLongStateOf(0L)
    /** The sync bar is open (Left/Right adjust the delay). */
    var syncing by mutableStateOf(false)
    /** What the sync bar adjusts: "sub" or "audio". */
    var syncKind by mutableStateOf("sub")
    /** In the sync bar, the Azzera button is highlighted instead of the value. */
    var syncOnReset by mutableStateOf(false)
}

/** "+0,3 s", "−1,5 s", "0,0 s" (or "+0.3 s"… in English): the app language's decimal mark, real minus sign. */
fun formatSubDelay(ms: Long): String {
    val v = String.format(Lang.locale, "%.1f", kotlin.math.abs(ms) / 1000.0)
    return when { ms > 0 -> "+$v s"; ms < 0 -> "−$v s"; else -> "$v s" }
}

/** "+90 ms", "−40 ms", "0 ms" (real minus sign). */
fun formatAudioDelay(ms: Long): String = when {
    ms > 0 -> "+$ms ms"; ms < 0 -> "−${-ms} ms"; else -> "0 ms"
}

interface PlayerActions {
    fun playPause()
    fun seekBy(ms: Long)
    /**
     * A skip key (Left/Right on the timeline, OK on −N s / +N s): pass every KeyDown and KeyUp. A press seeks at
     * once; held, only the playhead moves, faster and faster, and the film seeks when the key is released.
     */
    fun skipKey(forward: Boolean, event: android.view.KeyEvent)
    fun openSheet(kind: String)
    fun toggleStats()
    fun playNext()
    fun cancelNext()
    fun touched()
    fun hideControls()
    /** From the timeline alone, open the full controls (buttons included). */
    fun expandControls()
}

@Composable
fun PlayerOverlay(ui: PlayerUi, actions: PlayerActions) {
    Box(Modifier.fillMaxSize()) {
        if (ui.loading && ui.error == null) {
            if (ui.veiled) Box(Modifier.fillMaxSize().background(Color.Black)) else LoadingScreen(ui)
        }
        ui.error?.let {
            Box(Modifier.align(Alignment.Center).widthIn(max = 900.dp).background(pal.surface, CardShape).padding(28.dp)) {
                Text(it, color = pal.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (ui.showStats && ui.stats.isNotEmpty() && ui.sheet == null && !ui.syncing) StatsPanel(ui, Modifier.align(Alignment.TopEnd))

        AnimatedVisibility(ui.controls && ui.upNext == null && !ui.loading, enter = fadeIn(), exit = fadeOut()) {
            Controls(ui, actions)
        }
        AnimatedVisibility(ui.sheet != null, Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally { it } + fadeIn(), exit = slideOutHorizontally { it } + fadeOut()) {
            TrackSheet(ui)
        }
        ui.upNext?.let { UpNextCard(it, ui.countdown, actions, Modifier.align(Alignment.BottomEnd)) }
        AnimatedVisibility(ui.syncing && ui.upNext == null, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            SyncBar(ui)
        }
    }
}

/**
 * Subtitle or audio delay, at the top so the subtitles stay visible below while you adjust. Keys are handled by
 * PlayerActivity (nothing here takes focus): Left/Right adjust, Down/Up move between value and Azzera.
 */
@Composable
private fun SyncBar(ui: PlayerUi) {
    val audio = ui.syncKind == "audio"
    val ms = if (audio) ui.audioDelayMs else ui.subDelayMs
    Column(
        Modifier.padding(top = 36.dp).width(420.dp).background(pal.surface.copy(alpha = 0.96f), CardShape)
            .padding(horizontal = 26.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (audio) Lang.s.audioDelay else Lang.s.subtitleDelay, color = pal.muted, fontFamily = Sans, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        // The value: highlighted (accent ring) when Left/Right adjust it.
        val onValue = !ui.syncOnReset
        Row(
            Modifier.background(if (onValue) pal.surfaceHigh else Color.Transparent, PillShape)
                .then(if (onValue) Modifier.border(2.dp, pal.accent, PillShape) else Modifier)
                .padding(horizontal = 22.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("◀", color = pal.text.copy(alpha = if (onValue) 0.8f else 0.3f), fontSize = 18.sp)
            Text(if (audio) formatAudioDelay(ms) else formatSubDelay(ms), color = pal.text, style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 22.dp))
            Text("▶", color = pal.text.copy(alpha = if (onValue) 0.8f else 0.3f), fontSize = 18.sp)
        }
        Text(
            when {
                ms > 0 -> if (audio) Lang.s.audioLater else Lang.s.subsLater
                ms < 0 -> if (audio) Lang.s.audioEarlier else Lang.s.subsEarlier
                else -> Lang.s.noDelay
            },
            color = pal.muted, fontFamily = Sans, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(14.dp))
        // Azzera: drawn like a PillButton, focused look when highlighted; dimmed when there is nothing to reset.
        val onReset = ui.syncOnReset
        Row(
            Modifier.background(if (onReset) pal.accent else pal.surfaceHigh, PillShape)
                .padding(horizontal = 20.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val c = when { onReset -> pal.onAccent; ms == 0L -> pal.text.copy(alpha = 0.4f); else -> pal.text }
            Icon(Icons.Default.RestartAlt, null, tint = c, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(Lang.s.reset, color = c, style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(12.dp))
        Text(Lang.s.syncHelp, color = pal.muted, fontFamily = Sans, fontSize = 12.sp)
    }
}

@Composable
private fun LoadingScreen(ui: PlayerUi) {
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        ui.backdrop?.let {
            AsyncImage(img(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(pal.bg.copy(alpha = 0.78f)))
        }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(ui.title, style = MaterialTheme.typography.displaySmall, color = pal.text)
            if (ui.subtitle.isNotEmpty()) Text(ui.subtitle, color = pal.muted, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(26.dp))
            LoadingDots()
        }
    }
}

@Composable
private fun Controls(ui: PlayerUi, actions: PlayerActions) {
    val playFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    val subsFocus = remember { FocusRequester() }
    val timelineFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val fwdFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    // Down from the timeline returns to the button you left (Play when the controls open). Left to the focus
    // search, the button nearest the full-width timeline won, which was Audio. (focusRestorer on the row put
    // focus on the row itself, so no button was selected.)
    var lastButton by remember { mutableStateOf(playFocus) }
    fun Modifier.button(fr: FocusRequester) = focusRequester(fr).onFocusChanged { if (it.isFocused) lastButton = fr }
    val full = !ui.timelineOnly
    // While a panel is open nothing under it may take focus: when the panel swaps its list (tracks <-> online
    // search) the focused row goes away for a frame, and focus used to land on the timeline, flashing its playhead.
    Box(Modifier.fillMaxSize().focusProperties { canFocus = ui.sheet == null }) {
        // Top: title
        if (full) Column(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(pal.bg.copy(alpha = 0.85f), Color.Transparent)))
                .padding(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 60.dp),
        ) {
            Text(ui.title, style = MaterialTheme.typography.headlineLarge, color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ui.subtitle.isNotEmpty()) Text(ui.subtitle, color = pal.text.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyLarge)
        }
        // Bottom: timeline + buttons
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, pal.bg.copy(alpha = if (full) 0.92f else 0.8f))))
                .padding(start = 56.dp, end = 56.dp, top = if (full) 80.dp else 60.dp, bottom = 40.dp),
        ) {
            Timeline(ui, actions, timelineFocus, down = lastButton)
            if (full) Spacer(Modifier.height(22.dp))
            if (full) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val back = it.filmografo.tv.Graph.prefs.skipBackS
                val fwd = it.filmografo.tv.Graph.prefs.skipForwardS
                PillButton("$back s", { actions.touched(); actions.seekBy(-back * 1000L) }, Modifier.button(backFocus).holdToScrub(actions, forward = false),
                    icon = skipIcon(back, forward = false))
                PillButton(if (ui.playing) Lang.s.pause else Lang.s.play, { actions.touched(); actions.playPause() },
                    Modifier.button(playFocus), if (ui.playing) Icons.Default.Pause else Icons.Default.PlayArrow, primary = true,
                    sizeFor = listOf(Lang.s.play, Lang.s.pause))
                PillButton("$fwd s", { actions.touched(); actions.seekBy(fwd * 1000L) }, Modifier.button(fwdFocus).holdToScrub(actions, forward = true),
                    icon = skipIcon(fwd, forward = true))
                Spacer(Modifier.weight(1f))
                PillButton("Audio", { actions.openSheet("audio") }, Modifier.button(audioFocus), Icons.Outlined.MusicNote)
                PillButton(Lang.s.subtitles, { actions.openSheet("subs") }, Modifier.button(subsFocus), Icons.Outlined.Subtitles)
                PillButton("Info", { actions.touched(); actions.toggleStats() }, Modifier.button(infoFocus), Icons.Outlined.Info,
                    selected = ui.showStats)
            }
        }
    }
    // Opened by Left/Right on the film: the timeline is selected. Opened with OK, or grown from the timeline with
    // Down: the Play/Pause button.
    LaunchedEffect(ui.timelineOnly, ui.shownCount) {
        androidx.compose.runtime.withFrameNanos { }
        if (ui.timelineOnly) tryFocus(timelineFocus) else tryFocus(playFocus)
    }
    // Panel closed: back to the button that opened it. Only on a real close: when the controls (re)open, sheet is
    // already null and focus must stay on Play / the timeline.
    var sheetWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.sheet) {
        if (ui.sheet != null) { sheetWasOpen = true; return@LaunchedEffect }
        if (!sheetWasOpen) return@LaunchedEffect
        sheetWasOpen = false
        kotlinx.coroutines.delay(150) // let the panel start sliding out, or its removal resets focus
        when (ui.lastSheet) {
            "audio" -> tryFocus(audioFocus); "subs" -> tryFocus(subsFocus)
        }
    }
}

/** Numbered icons exist for 5, 10 and 30 s; other steps get plain rewind / fast-forward arrows. */
private fun skipIcon(seconds: Int, forward: Boolean) = if (forward) when (seconds) {
    5 -> Icons.Default.Forward5; 10 -> Icons.Default.Forward10; 30 -> Icons.Default.Forward30
    else -> Icons.Default.FastForward
} else when (seconds) {
    5 -> Icons.Default.Replay5; 10 -> Icons.Default.Replay10; 30 -> Icons.Default.Replay30
    else -> Icons.Default.FastRewind
}

private fun isOk(k: Key) = k == Key.DirectionCenter || k == Key.Enter || k == Key.NumPadEnter

/**
 * On −N s / +N s: OK goes to [PlayerActions.skipKey] (a press skips, holding it scrubs). Its release is taken too,
 * so the button's own click doesn't skip a second time.
 */
private fun Modifier.holdToScrub(actions: PlayerActions, forward: Boolean) = onPreviewKeyEvent { e ->
    if (!isOk(e.key) || (e.type != KeyEventType.KeyDown && e.type != KeyEventType.KeyUp)) return@onPreviewKeyEvent false
    actions.skipKey(forward, e.nativeKeyEvent)
    true
}

/**
 * The progress bar, selectable: Left/Right jump back/forward by the skip lengths from Impostazioni (a press seeks
 * at once; held, the playhead scrubs faster and faster and the film seeks on release), OK pauses/resumes, Up hides
 * the controls, Down opens the buttons (or moves to them).
 */
@Composable
private fun Timeline(ui: PlayerUi, actions: PlayerActions, focus: FocusRequester, down: FocusRequester) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.focusRequester(focus)
            .focusProperties { this.down = down }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) {
                    if (e.type == KeyEventType.KeyDown || e.type == KeyEventType.KeyUp)
                        actions.skipKey(e.key == Key.DirectionRight, e.nativeKeyEvent)
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> { actions.hideControls(); true }
                    Key.DirectionDown -> if (ui.timelineOnly) { actions.expandControls(); true } else false
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { actions.touched(); actions.playPause(); true }
                    else -> false
                }
            }
            .focusable()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(formatTime(ui.position), color = pal.text, fontFamily = Sans, fontSize = if (focused) 17.sp else 15.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.width(16.dp))
        SeekBar(ui, focused, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text("−" + formatTime((ui.duration - ui.position).coerceAtLeast(0)), color = pal.text.copy(alpha = 0.75f),
            fontFamily = Sans, fontSize = 15.sp)
    }
}

@Composable
private fun SeekBar(ui: PlayerUi, focused: Boolean, modifier: Modifier = Modifier) {
    val progress = if (ui.duration > 0) (ui.position.toFloat() / ui.duration).coerceIn(0f, 1f) else 0f
    val knob = 18.dp
    // Selected: thicker bar with a round playhead and a soft glow.
    BoxWithConstraints(modifier.height(knob), contentAlignment = Alignment.CenterStart) {
        val bar = if (focused) 8.dp else 6.dp
        Box(Modifier.fillMaxWidth().height(bar).clip(PillShape).background(pal.text.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxWidth(ui.buffered.coerceIn(0f, 1f)).fillMaxHeight().background(pal.text.copy(alpha = 0.22f)))
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(PillShape).background(pal.accent))
        }
        if (focused) {
            val x = (maxWidth - knob) * progress
            // Glow: a radial gradient centred on the playhead (an elevation shadow would fall below and to the side).
            // As soft as the other focus glows (pills 0.35, tiles 0.45): from the playhead's edge (knob / glow ≈ 0.45
            // of the radius) it fades out.
            val glow = 40.dp
            Box(Modifier.offset(x = x - (glow - knob) / 2).requiredSize(glow)
                .background(Brush.radialGradient(
                    0f to pal.accent.copy(alpha = 0.35f), 0.45f to pal.accent.copy(alpha = 0.3f),
                    0.72f to pal.accent.copy(alpha = 0.1f), 1f to Color.Transparent), CircleShape))
            Box(Modifier.offset(x = x).size(knob).clip(CircleShape).background(pal.text))
        }
    }
}

@Composable
private fun TrackSheet(ui: PlayerUi) {
    val focus = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val selectedIndex = ui.sheetFocus.takeIf { it in ui.options.indices }
        ?: ui.options.indexOfFirst { it.selected }.coerceAtLeast(0)
    Column(
        Modifier.fillMaxHeight().width(480.dp).background(pal.surface.copy(alpha = 0.97f), RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp))
            .padding(top = 44.dp),
    ) {
        Text(ui.sheetTitle ?: if (ui.sheet == "audio") "Audio" else Lang.s.subtitles, style = MaterialTheme.typography.headlineMedium, color = pal.text,
            modifier = Modifier.padding(horizontal = 28.dp))
        // The list clips its items: keep the margins inside it, so the focused row's glow isn't cut off.
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 18.dp, bottom = 28.dp)) {
            // Stable keys: when the sync rows appear above, focus stays on the row you chose, not on its old index.
            itemsIndexed(ui.options, key = { i, o -> "${o.title}|${o.detail}|" + ui.options.take(i).count { it.title == o.title && it.detail == o.detail } }) { i, o ->
                val fr = when { i == selectedIndex -> focus; i == 0 -> firstRow; else -> null }
                Tile({ o.apply() }, Modifier.fillMaxWidth().let { if (fr != null) it.focusRequester(fr) else it },
                    focusedScale = 1.02f, container = if (o.selected) pal.surfaceHigh else pal.surface) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(o.title, color = pal.text, style = MaterialTheme.typography.titleMedium)
                            o.detail?.let { Text(it, color = pal.muted, fontSize = 13.sp, fontFamily = Sans, maxLines = 1,
                                overflow = TextOverflow.Ellipsis) }
                        }
                        if (o.selected) Icon(Icons.Default.Check, null, tint = pal.accent, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
    // The selected track may be far down a long list: bring it into the list first, then focus it.
    LaunchedEffect(ui.sheet, ui.sheetPage) {
        // This also re-runs while the panel slides out (sheet == null): don't touch focus then.
        if (ui.sheet == null) return@LaunchedEffect
        ui.lastSheet = ui.sheet
        listState.scrollToItem(if (selectedIndex <= 4) 0 else selectedIndex - 2)
        androidx.compose.runtime.withFrameNanos { }
        if (!tryFocus(focus)) tryFocus(firstRow)
    }
}

@Composable
private fun StatsPanel(ui: PlayerUi, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(28.dp).background(pal.bg.copy(alpha = 0.82f), CardShape).padding(18.dp).widthIn(max = 760.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ui.stats.forEach { (k, v) ->
            Row {
                Text(k, color = pal.accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(150.dp))
                Text(v, color = pal.text, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun UpNextCard(next: Card, countdown: Int, actions: PlayerActions, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    Row(
        modifier.padding(44.dp).background(pal.surface.copy(alpha = 0.96f), CardShape).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        AsyncImage(img(next.still ?: next.backdrop), null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(250.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Lang.s.nextEpisodeIn(countdown), color = pal.accent, fontFamily = Sans, fontSize = 14.sp)
            Text(next.title, color = pal.text, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(next.episodeCode, color = pal.muted, fontFamily = Sans, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(Lang.s.playNow, actions::playNext, Modifier.focusRequester(focus), Icons.Default.PlayArrow, primary = true)
                PillButton(Lang.s.cancel, actions::cancelNext)
            }
        }
    }
    LaunchedEffect(next.id) { runCatching { focus.requestFocus() } }
}
