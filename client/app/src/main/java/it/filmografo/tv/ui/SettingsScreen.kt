package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.SwitchDefaults
import androidx.tv.material3.Text
import it.filmografo.tv.BuildConfigCompat
import it.filmografo.tv.Graph
import it.filmografo.tv.R
import it.filmografo.tv.data.Prefs
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(onDone: () -> Unit) {
    var url by remember { mutableStateOf(Graph.prefs.serverUrl) }
    var token by remember { mutableStateOf(Graph.prefs.token) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }

    Box(Modifier.fillMaxSize().background(pal.bg), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(640.dp).background(pal.surface, CardShape).padding(36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_mark), null, Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Text("Filmografo", style = MaterialTheme.typography.displaySmall, color = pal.text)
            }
            Text(Lang.s.setupIntro, color = pal.muted, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(6.dp))
            Text(Lang.s.serverAddress, color = pal.text, style = MaterialTheme.typography.labelLarge)
            TvTextField(url, { url = it }, Prefs.SERVER_HINT, Modifier.fillMaxWidth().focusRequester(first))
            Text(Lang.s.tokenLabel, color = pal.text, style = MaterialTheme.typography.labelLarge)
            TvTextField(token, { token = it }, "token", Modifier.fillMaxWidth(), password = true)
            Spacer(Modifier.height(6.dp))
            PillButton(if (busy) Lang.s.connecting else Lang.s.connect, {
                if (busy) return@PillButton
                busy = true; error = null
                val oldUrl = Graph.prefs.serverUrl; val oldToken = Graph.prefs.token
                Graph.prefs.serverUrl = url; Graph.prefs.token = token
                scope.launch {
                    try {
                        Graph.api.ping(); onDone()
                    } catch (e: Exception) {
                        error = Lang.s.connectionFailed(e.message)
                        Graph.prefs.serverUrl = oldUrl
                        if (oldToken.isEmpty()) Graph.prefs.clearToken() else Graph.prefs.token = oldToken
                    } finally { busy = false }
                }
            }, primary = true)
            error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFE8826E)) }
        }
    }
    RequestFocusOnce(first)
}

@Composable
fun SettingsScreen(onReset: () -> Unit, onSpeedTest: () -> Unit) {
    val scroll = rememberScrollState()
    MinimalScrolling(scroll) { SettingsBody(scroll, onReset, onSpeedTest) }
}

@Composable
private fun SettingsBody(scroll: androidx.compose.foundation.ScrollState, onReset: () -> Unit, onSpeedTest: () -> Unit) {
    val p = Graph.prefs
    var dv7 by remember { mutableStateOf(p.dvProfile7) }
    var matchFps by remember { mutableStateOf(p.matchFrameRate) }
    var stats by remember { mutableStateOf(p.showStats) }
    var subScale by remember { mutableStateOf(p.subtitleScale) }
    var skipBack by remember { mutableStateOf(p.skipBackS) }
    var skipFwd by remember { mutableStateOf(p.skipForwardS) }
    var lastAudio by remember { mutableStateOf(p.lastAudioLang) }
    var lastSub by remember { mutableStateOf(p.lastSubChoice) }
    val first = remember { FocusRequester() }

    Column(Modifier.fillMaxSize().verticalScroll(scroll)
        .padding(start = 56.dp, end = 56.dp, top = LocalTopInset.current + 8.dp, bottom = 56.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)) {
        val s = Lang.s
        Text(s.settings, style = MaterialTheme.typography.headlineLarge, color = pal.text)

        // Each language is named in itself, so it can be found whatever the current one is.
        Group(s.language) {
            val langs = choiceEntry(Lang.code)
            Row(Modifier.rowEntry(langs), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Italiano", { Lang.set("it") }, langs.item("it").focusRequester(first), selected = Lang.code == "it")
                PillButton("English", { Lang.set("en") }, langs.item("en"), selected = Lang.code == "en")
            }
        }

        Group(s.appearance) {
            val themes = choiceEntry(ThemeState.id)
            Row(Modifier.rowEntry(themes), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Palettes.forEach { t ->
                    val selected = ThemeState.id == t.id
                    Tile({ ThemeState.set(t.id) }, themes.item(t.id).width(300.dp).height(110.dp),
                        focusedScale = 1.04f, container = t.bg) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Swatches(t)
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text(t.name, color = t.text, fontFamily = Serif, fontSize = 20.sp)
                                Text(if (selected) s.inUse else s.selectToUse, color = if (selected) t.accent else t.muted,
                                    fontFamily = Sans, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        Group(s.playback) {
            Toggle(s.dv7Title, if (dv7) s.dv7On else s.dv7Off, dv7) {
                dv7 = it; p.dvProfile7 = it
            }
            Toggle(s.matchRateTitle, s.matchRateSubtitle, matchFps) {
                matchFps = it; p.matchFrameRate = it
            }
            Toggle(s.statsTitle, s.statsSubtitle, stats) {
                stats = it; p.showStats = it
            }
            Text(s.subtitleSize, color = pal.text, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 6.dp))
            val sizes = choiceEntry(subScale)
            Row(Modifier.rowEntry(sizes), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(0.8f to s.subSmall, 1f to s.subNormal, 1.25f to s.subLarge, 1.5f to s.subHuge).forEach { (v, l) ->
                    PillButton(l, { subScale = v; p.subtitleScale = v }, sizes.item(v), selected = subScale == v)
                }
            }
            // The languages last picked by hand in the player: the next titles start with them.
            Column(Modifier.padding(top = 6.dp)) {
                Text(s.rememberedLanguages, color = pal.text, style = MaterialTheme.typography.titleMedium)
                val audioText = lastAudio?.let { langName(it) } ?: s.automaticLower
                val subText = when (val v = lastSub) {
                    null -> s.automaticLower
                    "off" -> s.noneLower
                    else -> langName(v.substringBefore('|')) + if (v.endsWith("|forced")) " (${s.forcedTag})" else ""
                }
                Text(s.rememberedLanguagesValue(audioText, subText), color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                Text(s.rememberedLanguagesHint, color = pal.muted, style = MaterialTheme.typography.bodySmall)
            }
            // Always there: removing the focused button would send focus back to the top of the page.
            PillButton(s.reset, { p.clearRememberedLanguages(); lastAudio = null; lastSub = null })
            SkipChoice(s.skipBack, s.skipBackHint, skipBack) {
                skipBack = it; p.skipBackS = it
            }
            SkipChoice(s.skipForward, s.skipForwardHint, skipFwd) {
                skipFwd = it; p.skipForwardS = it
            }
        }

        Group(s.network) {
            Tile(onSpeedTest, Modifier.fillMaxWidth(), focusedScale = 1.01f, container = pal.surfaceHigh) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.connectionTest, color = pal.text, style = MaterialTheme.typography.titleMedium)
                        Text(s.connectionTestHint,
                            color = pal.muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    androidx.tv.material3.Icon(androidx.compose.material.icons.Icons.Outlined.NetworkCheck, null,
                        tint = pal.accent, modifier = Modifier.size(26.dp))
                }
            }
        }

        Group("Server") {
            Text(p.serverUrl, color = pal.text, style = MaterialTheme.typography.bodyLarge)
            // Signing out needs a second press: easy to hit by accident with a remote.
            var confirm by remember { mutableStateOf(false) }
            PillButton(if (confirm) s.pressAgainToSignOut else s.changeServer, {
                if (confirm) { p.clearToken(); onReset() } else confirm = true
            }, selected = confirm)
        }

        Group(s.updates) { UpdateSettings() }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Filmografo ${BuildConfigCompat.VERSION}", color = pal.muted, style = MaterialTheme.typography.bodySmall)
            // Required by TMDB's API terms of use.
            Text(s.tmdbNotice, color = pal.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    RequestFocusOnce(first)
}

/**
 * A row of choices: Up/Down into it lands on the selected one. The focus search took the pill nearest the
 * element above or below, which under a full-width setting was the last pill.
 */
@Composable
private fun choiceEntry(selected: Any): RowEntry = rememberRowEntry().also { it.preferred = selected }

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(pal.surface, CardShape).padding(horizontal = 26.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = pal.text)
        content()
    }
}

private val skipSteps = listOf(5, 10, 15, 30, 60)

@Composable
private fun SkipChoice(title: String, subtitle: String, value: Int, onPick: (Int) -> Unit) {
    Column(Modifier.padding(top = 6.dp)) {
        Text(title, color = pal.text, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
    }
    val steps = choiceEntry(value)
    Row(Modifier.rowEntry(steps), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        skipSteps.forEach { s -> PillButton("$s s", { onPick(s) }, steps.item(s), selected = value == s) }
    }
}

@Composable
private fun Swatches(t: Palette) {
    Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
        listOf(t.surfaceHigh, t.text, t.accent).forEach { c ->
            Box(Modifier.size(28.dp).clip(CircleShape).background(c).border(2.dp, t.bg, CircleShape))
        }
    }
}

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Tile({ onChange(!checked) }, Modifier.fillMaxWidth(), focusedScale = 1.01f, container = pal.surfaceHigh) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = pal.text, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
            }
            Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(
                checkedThumbColor = pal.onAccent, checkedTrackColor = pal.accent,
                uncheckedThumbColor = pal.muted, uncheckedTrackColor = pal.surface))
        }
    }
}
