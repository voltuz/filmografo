package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Finding
import it.filmografo.tv.data.SpeedReport
import it.filmografo.tv.data.SpeedTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Warn = Color(0xFFE3B35C)
private val Bad = Color(0xFFE8826E)

@Composable
private fun levelColor(level: String) = when (level) {
    "ok" -> pal.watched; "warn" -> Warn; "bad" -> Bad; else -> pal.muted
}

private fun levelIcon(level: String) = when (level) {
    "ok" -> Icons.Outlined.CheckCircle; "warn" -> Icons.Outlined.WarningAmber; "bad" -> Icons.Outlined.ErrorOutline
    else -> Icons.Outlined.Info
}

private fun num(x: Double?) = when {
    x == null -> "—"
    x >= 10 -> "%.0f".format(x)
    else -> "%.1f".format(x)
}

/** Impostazioni → Test della connessione: speed, latency, packet loss and what they mean for playback. */
@Composable
fun SpeedTestScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val startFocus = remember { FocusRequester() }
    var report by remember { mutableStateOf<SpeedReport?>(null) }
    var previous by remember { mutableStateOf(true) }  // the report shown is an earlier run
    var progress by remember { mutableStateOf<SpeedTest.Progress?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        report = runCatching { Graph.api.speedHistory().firstOrNull { it.client == "shield" } }.getOrNull()
    }

    fun start() {
        if (job?.isActive == true) return
        error = null
        job = scope.launch {
            try {
                progress = SpeedTest.Progress(0, "Mi collego al server…")
                report = SpeedTest(context).run { progress = it }
                previous = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Test non riuscito: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                progress = null
            }
        }
    }

    MinimalScrolling(scroll) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Test della connessione", style = MaterialTheme.typography.headlineLarge, color = pal.text)
                    Text("Velocità, latenza e pacchetti persi tra questo Shield e il NAS", color = pal.muted,
                        style = MaterialTheme.typography.bodyLarge)
                }
                PillButton(if (report == null) "Avvia il test" else "Ripeti il test", { start() },
                    Modifier.focusRequester(startFocus), Icons.Outlined.NetworkCheck, primary = true)
            }

            val p = progress
            when {
                p != null -> Running(p)
                error != null -> Text(error!!, color = Bad, style = MaterialTheme.typography.bodyLarge)
                report == null -> Text("Dura circa 25 secondi. Mentre è in corso, meglio non guardare altro sulla stessa rete.",
                    color = pal.muted, style = MaterialTheme.typography.bodyLarge)
            }
            val r = report
            if (r != null && p == null) Result(r, previous)
        }
    }
    RequestFocusOnce(startFocus)
}

@Composable
private fun Running(p: SpeedTest.Progress) {
    Column(Modifier.fillMaxWidth().background(pal.surface, CardShape).padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LoadingDots()
            Spacer(Modifier.width(16.dp))
            Text(p.label, color = pal.text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text("Passo ${maxOf(p.step, 1)} di ${SpeedTest.STEPS}", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(PillShape).background(pal.bg)) {
            Box(Modifier.fillMaxWidth(p.step / SpeedTest.STEPS.toFloat()).fillMaxHeight().clip(PillShape).background(pal.accent))
        }
        p.liveMbps?.let {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(num(it), color = pal.text, fontFamily = Serif, fontSize = 56.sp)
                Text("  Mb/s", color = pal.muted, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 10.dp))
            }
        }
    }
}

@Composable
private fun Result(r: SpeedReport, previous: Boolean) {
    // Verdict
    Row(Modifier.fillMaxWidth().background(pal.surface, CardShape).padding(horizontal = 26.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(levelIcon(r.verdict.level), null, tint = levelColor(r.verdict.level), modifier = Modifier.size(34.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(r.verdict.title, color = pal.text, style = MaterialTheme.typography.headlineSmall)
            if (previous && r.time > 0) {
                val whenText = SimpleDateFormat("d MMMM, HH:mm", Locale.ITALIAN).format(Date((r.time * 1000).toLong()))
                Text("Ultimo test, $whenText", color = pal.muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    // Numbers
    val loss = r.lossPct?.let { idle -> "${num(idle)}%" + (r.lossLoadedPct?.let { " · ${num(it)}% sotto carico" } ?: "") }
        ?: r.retransPct?.let { "${num(it)}% ritrasmesso" } ?: "—"
    val net = r.network
    val netText = when (net?.type) {
        "ethernet" -> "Cavo"
        "wifi" -> listOfNotNull("Wi-Fi", net.freqMhz?.let { if (it >= 5925) "6 GHz" else if (it >= 4900) "5 GHz" else "2,4 GHz" },
            net.rssi?.let { "$it dBm" }).joinToString(" · ")
        else -> "—"
    }
    val metrics = listOf(
        Triple("Download", num(r.downloadMbps), "Mb/s"),
        Triple("Secondo più lento", num(r.downloadWorstMbps), "Mb/s"),
        Triple("Upload", num(r.uploadMbps), "Mb/s"),
        Triple("Latenza", num(r.latency?.avg), "ms"),
        Triple("Variazione (jitter)", num(r.latency?.jitter), "ms"),
        Triple("Latenza sotto carico", num(r.loadedLatency?.avg), "ms"),
        Triple("Pacchetti persi", loss, ""),
        Triple("Disco del NAS", num(r.disk?.mbps), "Mb/s"),
        Triple("Rete", netText, net?.linkMbps?.let { "collegamento $it Mb/s" } ?: ""),
    )
    metrics.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            row.forEach { (label, value, unit) -> Metric(label, value, unit, Modifier.weight(1f)) }
        }
    }

    // What it means
    Text("Cosa significa", style = MaterialTheme.typography.titleLarge, color = pal.text, modifier = Modifier.padding(top = 6.dp))
    r.findings.forEach { FindingRow(it) }
}

@Composable
private fun Metric(label: String, value: String, unit: String, modifier: Modifier) {
    Column(modifier.background(pal.surface, CardShape).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(label.uppercase(), color = pal.muted, fontSize = 12.sp, fontFamily = Sans, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = pal.text, fontFamily = Serif, fontSize = if (value.length > 12) 18.sp else 28.sp, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", color = pal.muted, fontSize = 13.sp, fontFamily = Sans,
                modifier = Modifier.padding(bottom = 4.dp), maxLines = 1)
        }
    }
}

/** Focusable, so the remote can scroll down through them. */
@Composable
private fun FindingRow(f: Finding) {
    Tile({}, Modifier.fillMaxWidth(), focusedScale = 1.01f, container = pal.surface) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.Top) {
            Icon(levelIcon(f.level), null, tint = levelColor(f.level), modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(f.title, color = pal.text, style = MaterialTheme.typography.titleMedium)
                if (f.detail.isNotEmpty()) Text(f.detail, color = pal.muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
