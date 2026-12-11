package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.BuildConfigCompat
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Release
import it.filmografo.tv.data.UpdateState
import it.filmografo.tv.data.Updater
import kotlinx.coroutines.launch

/**
 * Offers a newer GitHub release once per version: "Later" remembers the version and the popup stays away for it
 * (the gear's dot and Settings still show it). While the update downloads and installs, the popup shows progress.
 */
@Composable
fun UpdatePopup() {
    val state by Updater.state.collectAsState()
    val release = state.release ?: return
    var dismissed by remember { mutableStateOf(Graph.prefs.updateDismissed) }
    if (release.version == dismissed) return
    val working = state is UpdateState.Downloading || state is UpdateState.Installing
    fun later() { Graph.prefs.updateDismissed = release.version; dismissed = release.version }
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = { if (!working) later() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(680.dp).background(pal.surface, CardShape).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(Lang.s.updateAvailable(release.version), style = MaterialTheme.typography.headlineSmall, color = pal.text)
            Text(Lang.s.installedVersion(BuildConfigCompat.VERSION), color = pal.muted,
                style = MaterialTheme.typography.bodyMedium)
            ReleaseNotes(release, 230.dp)
            UpdateProgress(state)
            if (!working) {
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(Lang.s.updateNow, { Updater.install(context, release) }, Modifier.focusRequester(first),
                        icon = Icons.Outlined.SystemUpdate, primary = true)
                    PillButton(Lang.s.updateLater, { later() })
                }
            }
        }
    }
    LaunchedEffect(working) { if (!working) { androidx.compose.runtime.withFrameNanos { }; tryFocus(first) } }
}

/** "Updates" in Settings: the installed version, what GitHub has, and the buttons to check and to update. */
@Composable
fun UpdateSettings() {
    val state by Updater.state.collectAsState()
    val context = LocalContext.current
    val s = Lang.s
    Text(s.installedVersion(BuildConfigCompat.VERSION), color = pal.text, style = MaterialTheme.typography.bodyLarge)
    when (state) {
        UpdateState.Checking -> Text(s.checkingUpdates, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        UpdateState.UpToDate -> Text(s.upToDate, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        else -> state.release?.let { r ->
            Text(s.updateAvailable(r.version), color = pal.accent, style = MaterialTheme.typography.titleMedium)
            ReleaseNotes(r, 200.dp)
        }
    }
    UpdateProgress(state)
    val release = state.release
    val canInstall = release != null && (state is UpdateState.Available || state is UpdateState.Failed)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Stays in place while the update downloads and installs, so focus doesn't jump away from it.
        if (release != null) PillButton(s.update, { if (canInstall) Updater.install(context, release) },
            icon = Icons.Outlined.SystemUpdate, primary = true)
        PillButton(s.checkUpdates, { Updater.check(force = true) })
    }
}

/** Download progress, "installing", the hint about allowing installs, or the error. */
@Composable
private fun UpdateProgress(state: UpdateState) {
    val s = Lang.s
    when (state) {
        is UpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.downloadingUpdate((state.progress * 100).toInt()), color = pal.text,
                style = MaterialTheme.typography.bodyMedium)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(PillShape).background(pal.surfaceHigh)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(state.progress).background(pal.accent))
            }
        }
        is UpdateState.Installing -> Text(s.installingUpdate, color = pal.text, style = MaterialTheme.typography.bodyMedium)
        is UpdateState.Available -> if (state.needsPermission) {
            Text(s.allowInstalls, color = pal.accent, style = MaterialTheme.typography.bodyMedium)
        }
        is UpdateState.Failed -> Text(s.updateFailed(state.message), color = Color(0xFFE8826E),
            style = MaterialTheme.typography.bodyMedium)
        else -> Unit
    }
}

/**
 * The release's notes as plain text. Taller notes than [maxHeight] can be focused (Up from the buttons) and
 * scrolled with Up/Down; at either end the arrow moves focus on as usual.
 */
@Composable
private fun ReleaseNotes(release: Release, maxHeight: Dp) {
    val text = remember(release) { plainNotes(release.notes) }
    if (text.isEmpty()) return
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 90.dp.toPx() }
    var focused by remember { mutableStateOf(false) }
    val scrollable = scroll.maxValue > 0
    Box(
        Modifier.fillMaxWidth().heightIn(max = maxHeight)
            .clip(CardShape)
            .border(2.dp, if (focused) pal.accent else Color.Transparent, CardShape)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when {
                    e.key == Key.DirectionDown && scroll.value < scroll.maxValue -> { scope.launch { scroll.animateScrollBy(step) }; true }
                    e.key == Key.DirectionUp && scroll.value > 0 -> { scope.launch { scroll.animateScrollBy(-step) }; true }
                    else -> false
                }
            }
            .then(if (scrollable) Modifier.focusable() else Modifier)
            .background(pal.surfaceHigh)
            .verticalScroll(scroll)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(text, color = pal.text.copy(alpha = 0.86f), style = MaterialTheme.typography.bodyMedium)
    }
}

/** GitHub's Markdown as plain text: no **bold**, *italics*, `code` or # headings; list dashes become bullets. */
private fun plainNotes(md: String): String = md.replace("\r", "").lines().joinToString("\n") { line ->
    line.trimEnd()
        .replace(Regex("^#+\\s*"), "")
        .replace(Regex("^(\\s*)[-*] "), "$1• ")
        .replace("**", "")
        .replace(Regex("\\*([^*\\s][^*]*)\\*"), "$1")
        .replace("`", "")
}.replace(Regex("\n{3,}"), "\n\n").trim()
