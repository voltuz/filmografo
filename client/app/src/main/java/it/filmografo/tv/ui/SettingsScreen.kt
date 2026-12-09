package it.filmografo.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(onDone: () -> Unit) {
    var url by remember { mutableStateOf(Graph.prefs.serverUrl) }
    var token by remember { mutableStateOf(Graph.prefs.token) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Filmografo", style = MaterialTheme.typography.displaySmall, color = Gold)
            Text("Collega l'app al server sul NAS.", color = Paper)
            Text("Indirizzo del server", color = Muted)
            TvTextField(url, { url = it }, Prefs_DEFAULT, Modifier.width(620.dp).focusRequester(first))
            Text("Token (FILMOGRAFO_TOKEN nel file .env sul NAS)", color = Muted)
            TvTextField(token, { token = it }, "token", Modifier.width(620.dp), password = true)
            Button(enabled = !busy, onClick = {
                busy = true; error = null
                val oldUrl = Graph.prefs.serverUrl; val oldToken = Graph.prefs.token
                Graph.prefs.serverUrl = url; Graph.prefs.token = token
                scope.launch {
                    try {
                        Graph.api.ping(); onDone()
                    } catch (e: Exception) {
                        error = "Connessione non riuscita: ${e.message}"
                        Graph.prefs.serverUrl = oldUrl
                        if (oldToken.isEmpty()) Graph.prefs.clearToken() else Graph.prefs.token = oldToken
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Connessione…" else "Connetti") }
            error?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFE57373)) }
        }
    }
    RequestFocusOnce(first)
}

private const val Prefs_DEFAULT = it.filmografo.tv.data.Prefs.DEFAULT_SERVER

@Composable
fun SettingsScreen(onReset: () -> Unit) {
    val p = Graph.prefs
    var dv7 by remember { mutableStateOf(p.dvProfile7) }
    var matchFps by remember { mutableStateOf(p.matchFrameRate) }
    var stats by remember { mutableStateOf(p.showStats) }
    var subScale by remember { mutableStateOf(p.subtitleScale) }
    var scanText by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }

    LaunchedEffect(scanning) {
        while (scanning) {
            val s = runCatching { Graph.api.scanStatus() }.getOrNull()
            if (s != null) {
                scanText = if (s.running) "Scansione: ${s.phase}, ${s.filesSeen} file, ${s.filesProbed} analizzati"
                else "Scansione completata: ${s.filesSeen} file" + if (s.errors.isNotEmpty()) ", ${s.errors.size} errori" else ""
                if (!s.running) scanning = false
            }
            delay(1500)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 48.dp)) {
        ScreenTitle("Impostazioni")
        Column(Modifier.padding(horizontal = 48.dp).width(760.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Setting("Dolby Vision profilo 7",
                if (dv7) "Riproduci in Dolby Vision (strato base + RPU)" else "Riproduci lo strato base HDR10",
                dv7, Modifier.focusRequester(first)) { dv7 = it; p.dvProfile7 = it }
            Setting("Adatta frequenza del TV", "Cambia la frequenza di aggiornamento in base al film (23,976 Hz, 25 Hz…)",
                matchFps) { matchFps = it; p.matchFrameRate = it }
            Setting("Statistiche durante la riproduzione", "Mostra decoder, codec e passthrough audio",
                stats) { stats = it; p.showStats = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Dimensione sottotitoli", color = Paper, modifier = Modifier.width(260.dp))
                listOf(0.8f to "Piccoli", 1f to "Normali", 1.25f to "Grandi", 1.5f to "Enormi").forEach { (v, l) ->
                    androidx.tv.material3.FilterChip(selected = subScale == v, onClick = { subScale = v; p.subtitleScale = v }) { Text(l) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    scope.launch { runCatching { Graph.api.scan() }; scanning = true }
                }) { Text("Aggiorna libreria") }
                scanText?.let { Text(it, color = Muted) }
            }
            Text("Server: ${p.serverUrl}", color = Muted)
            OutlinedButton(onClick = { p.clearToken(); onReset() }) { Text("Cambia server") }
            Text("Filmografo ${it.filmografo.tv.BuildConfigCompat.VERSION}", color = Muted)
        }
    }
    RequestFocusOnce(first)
}

@Composable
private fun Setting(title: String, subtitle: String, checked: Boolean, modifier: Modifier = Modifier,
                    onChange: (Boolean) -> Unit) {
    androidx.tv.material3.ListItem(
        selected = false,
        onClick = { onChange(!checked) },
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}
