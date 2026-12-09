package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Api
import it.filmografo.tv.data.Detail
import it.filmografo.tv.data.MediaFile
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(nav: Nav, id: Long) {
    val tick = rememberRefreshTick()
    var reload by remember { mutableIntStateOf(0) }
    Loaded(load(id, tick, reload) { Graph.api.item(id) }) { d ->
        DetailContent(nav, d, onChanged = { reload++ })
    }
}

@Composable
private fun DetailContent(nav: Nav, d: Detail, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }
    var fileIndex by remember(d.id) {
        mutableIntStateOf(d.files.indexOfFirst { it.id == d.resume?.fileId }.coerceAtLeast(0))
    }
    val file = d.files.getOrNull(fileIndex)
    val resumeMs = d.resume?.positionMs ?: 0L

    Box(Modifier.fillMaxSize()) {
        Backdrop(d.backdrop ?: d.still)
        LazyColumn(contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                if (d.type == "episode") {
                    Text("${d.showTitle ?: ""}  ·  S%02dE%02d".format(d.season ?: 0, d.episode ?: 0),
                        color = Gold, style = MaterialTheme.typography.titleMedium)
                }
                Text(d.title, style = MaterialTheme.typography.displaySmall, color = Paper, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
                if (d.originalTitle != null && d.originalTitle != d.title) {
                    Text(d.originalTitle, color = Muted, fontStyle = FontStyle.Italic)
                }
            }
            item {
                val meta = listOfNotNull(
                    d.year?.toString(), formatRuntime(d.runtimeMin), d.genres.take(3).joinToString(", ").ifEmpty { null },
                    d.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
                    if (d.criterion) "Criterion" else null,
                ).joinToString("   ·   ")
                Text(meta, color = Paper.copy(alpha = 0.8f))
                if (d.directors.isNotEmpty()) {
                    Text((if (d.type == "movie") "Regia di " else "Creata da ") + d.directors.joinToString(", "),
                        color = Muted, modifier = Modifier.padding(top = 4.dp))
                }
                file?.let { Badges(it.info.badges, Modifier.padding(top = 10.dp)) }
            }
            item {
                d.tagline?.let { Text(it, color = Gold.copy(alpha = 0.9f), fontStyle = FontStyle.Italic) }
                d.overview?.let {
                    Text(it, color = Paper.copy(alpha = 0.9f), maxLines = 6, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 820.dp).padding(top = 6.dp),
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (file == null) {
                        Text("File non disponibile", color = Muted)
                    } else {
                        Button(onClick = { nav.play(d.id, file.id) }, modifier = Modifier.focusRequester(playFocus)) {
                            Icon(Icons.Default.PlayArrow, null, Modifier.size(ButtonDefaults.IconSize))
                            Text(if (resumeMs > 0) "  Riprendi da ${formatTime(resumeMs)}" else "  Riproduci")
                        }
                        if (resumeMs > 0) {
                            OutlinedButton(onClick = { nav.play(d.id, file.id, fromStart = true) }) {
                                Icon(Icons.Default.Replay, null, Modifier.size(ButtonDefaults.IconSize))
                                Text("  Dall'inizio")
                            }
                        }
                        if (d.files.size > 1) {
                            OutlinedButton(onClick = { fileIndex = (fileIndex + 1) % d.files.size }) {
                                Text("Versione ${fileIndex + 1}/${d.files.size}: ${file.edition ?: file.info.badges.take(2).joinToString(" ")}")
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            runCatching {
                                if (d.inWatchlist) Graph.api.removeFromList(Api.WATCHLIST, d.id)
                                else Graph.api.addToList(Api.WATCHLIST, d.id)
                            }
                            onChanged()
                        }
                    }) {
                        Icon(if (d.inWatchlist) Icons.Default.Check else Icons.Default.Add, null, Modifier.size(ButtonDefaults.IconSize))
                        Text(if (d.inWatchlist) "  In lista" else "  Da vedere")
                    }
                    OutlinedButton(onClick = {
                        scope.launch { runCatching { Graph.api.setWatched(d.id, !d.watched) }; onChanged() }
                    }) {
                        Icon(if (d.watched) Icons.Default.VisibilityOff else Icons.Default.Visibility, null,
                            Modifier.size(ButtonDefaults.IconSize))
                        Text(if (d.watched) "  Segna come non visto" else "  Segna come visto")
                    }
                    if (d.type == "episode" && d.showId != null) {
                        OutlinedButton(onClick = { nav.show(d.showId) }) {
                            Icon(Icons.Default.Tv, null, Modifier.size(ButtonDefaults.IconSize))
                            Text("  Serie")
                        }
                    }
                }
            }
            if (file != null) item { TechInfo(file) }
            if (d.collection != null) item {
                OutlinedButton(onClick = { nav.collection("saga:${d.collection}") }) { Text("Saga: ${d.collection}") }
            }
            if (d.cast.isNotEmpty()) item { CastRow(d) }
        }
    }
    RequestFocusOnce(playFocus, d.id)
}

@Composable
private fun TechInfo(file: MediaFile) {
    val i = file.info
    Column(
        Modifier.padding(top = 10.dp).background(Panel.copy(alpha = 0.75f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(16.dp).widthIn(max = 1000.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        i.video?.let { v ->
            val dv = v.dv?.let { " · Dolby Vision P${it.profile}" + if (it.el) " (FEL/MEL)" else "" } ?: ""
            val hdr = v.hdr.filter { it != "DV" }.joinToString(" ")
            InfoLine("Video", listOfNotNull(
                codecName(v.codec), v.bitDepth?.let { "$it-bit" }, if (v.width != null) "${v.width}×${v.height}" else null,
                v.fps?.let { "%.3f fps".format(it).replace(".000", "") }, hdr.ifEmpty { "SDR" },
            ).joinToString(" · ") + dv)
        }
        val main = i.audio.filterNot { it.commentary }
        if (main.isNotEmpty()) InfoLine("Audio", main.joinToString("   |   ") { "${it.label} ${langName(it.lang)}" })
        val subs = i.subs.map { "${langName(it.lang)}${if (it.forced) " (forzati)" else ""} ${it.format}" } +
            file.externalSubs.map { "${langName(it.lang)}${if (it.forced) " (forzati)" else ""} ${it.codec.uppercase()} esterni" }
        if (subs.isNotEmpty()) InfoLine("Sottotitoli", subs.distinct().joinToString(", "))
        InfoLine("File", "${file.name}  ·  ${"%.1f".format(file.size / 1e9)} GB" +
            (i.bitrate?.let { "  ·  ${it / 1_000_000} Mb/s" } ?: ""))
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(label, color = Gold, fontSize = 13.sp, modifier = Modifier.width(100.dp))
        Text(value, color = Paper.copy(alpha = 0.9f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

fun codecName(c: String?) = when (c) {
    "hevc" -> "HEVC"; "h264" -> "AVC"; "av1" -> "AV1"; "vp9" -> "VP9"; "mpeg2video" -> "MPEG-2"
    "vc1" -> "VC-1"; null -> "?"; else -> c.uppercase()
}

@Composable
private fun CastRow(d: Detail) {
    Column {
        Text("Cast", style = MaterialTheme.typography.titleMedium, color = Paper, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            items(d.cast) { c ->
                var focused by remember { mutableStateOf(false) }
                Column(Modifier.width(110.dp).onFocusChanged { focused = it.isFocused }.focusable()
                    .background(if (focused) Paper.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent,
                        androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(4.dp)) {
                    Box(Modifier.size(90.dp).clip(CircleShape).background(Panel)) {
                        if (c.profile != null) AsyncImage(img(c.profile), null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize())
                    }
                    Text(c.name ?: "", color = Paper, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(c.character ?: "", color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
