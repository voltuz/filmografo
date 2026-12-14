package it.filmografo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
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
    Loaded(load(id, tick, reload, cacheKey = "item:$id") { Graph.api.item(id) }) { d ->
        MinimalScrolling { DetailContent(nav, d, onChanged = { reload++ }) }
    }
}

@Composable
private fun DetailContent(nav: Nav, d: Detail, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val playFocus = remember { FocusRequester() }
    // The cast or crew circle a person page was opened from, so Back lands on it again (NONE: on Play).
    var personKey by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableLongStateOf(FocusMemory.NONE) }
    val personFocus = remember { FocusRequester() }
    // Back from the bonus content list lands on its button again.
    var fromExtras by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val extrasFocus = remember { FocusRequester() }
    var fileIndex by remember(d.id) {
        mutableIntStateOf(d.files.indexOfFirst { it.id == d.resume?.fileId }.coerceAtLeast(0))
    }
    var pickVersion by remember { mutableStateOf(false) }
    val file = d.files.getOrNull(fileIndex)
    val resumeMs = d.resume?.positionMs ?: 0L

    Box(Modifier.fillMaxSize()) {
        Backdrop(d.backdrop ?: d.still)
        LazyColumn(state = listState, contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                if (d.type == "episode") {
                    Text("${d.showTitle ?: ""}  ·  " + Lang.s.seasonEpisode(d.season ?: 0, d.episode ?: 0),
                        color = pal.accent, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                }
                Text(d.title, style = MaterialTheme.typography.displaySmall, color = pal.text, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 940.dp))
                if (d.originalTitle != null && d.originalTitle != d.title) {
                    Text(d.originalTitle, color = pal.muted, fontStyle = FontStyle.Italic, fontFamily = Serif, fontSize = 18.sp)
                }
                Spacer(Modifier.height(14.dp))
                MetaLine(listOf(
                    d.year?.toString(), formatRuntime(d.runtimeMin), d.genres.take(3).joinToString(", ").ifEmpty { null },
                    d.rating?.takeIf { it > 0 }?.let { String.format(Lang.locale, "★ %.1f", it) }, if (d.criterion) "Criterion" else null,
                ))
                if (d.directors.isNotEmpty()) {
                    Text((if (d.type == "movie") Lang.s.directedBy else Lang.s.createdBy) + d.directors.joinToString(", "),
                        color = pal.muted, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
                }
                file?.let { Badges(it.info.badges, Modifier.padding(top = 14.dp)) }
                Spacer(Modifier.height(16.dp))
                d.tagline?.let {
                    Text(it, color = pal.accent, fontStyle = FontStyle.Italic, fontFamily = Serif, fontSize = 18.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 820.dp).padding(bottom = 6.dp))
                }
                d.overview?.let {
                    Text(it, color = pal.text.copy(alpha = 0.88f), maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 820.dp), style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp))
                }
                // Title, details and buttons form one block, so focusing Play keeps the title on screen.
                // Coming back up to the buttons (from the cast, say) shows the whole top of the page again.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 24.dp)
                    .onFocusChanged {
                        if (it.hasFocus) { personKey = FocusMemory.NONE; fromExtras = false }
                        if (it.hasFocus && listState.firstVisibleItemScrollOffset + listState.firstVisibleItemIndex > 0)
                            scope.launch { listState.animateScrollToItem(0) }
                    }) {
                    if (file == null) {
                        Text(Lang.s.fileUnavailable, color = pal.muted)
                    } else {
                        PillButton(if (resumeMs > 0) Lang.s.resumeFrom(formatTime(resumeMs)) else Lang.s.play,
                            { nav.play(d.id, file.id) }, Modifier.focusRequester(playFocus), Icons.Default.PlayArrow, primary = true)
                        if (resumeMs > 0) PillButton(Lang.s.fromStart, { nav.play(d.id, file.id, fromStart = true) }, icon = Icons.Outlined.Replay)
                        if (d.files.size > 1) PillButton(file.edition ?: Lang.s.version(fileIndex + 1), { pickVersion = true },
                            icon = Icons.Outlined.Layers)
                    }
                    PillButton(if (d.inWatchlist) Lang.s.inWatchlist else Lang.s.addToWatchlist, {
                        scope.launch {
                            runCatching {
                                if (d.inWatchlist) Graph.api.removeFromList(Api.WATCHLIST, d.id)
                                else Graph.api.addToList(Api.WATCHLIST, d.id)
                            }
                            onChanged()
                        }
                    }, icon = if (d.inWatchlist) Icons.Default.Check else Icons.Default.Add, selected = d.inWatchlist)
                    PillButton(if (d.watched) Lang.s.watched else Lang.s.markWatched, {
                        scope.launch { runCatching { Graph.api.setWatched(d.id, !d.watched) }; onChanged() }
                    }, icon = if (d.watched) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, selected = d.watched)
                    if (d.type == "episode" && d.showId != null) PillButton(Lang.s.series, { nav.show(d.showId) }, icon = Icons.Outlined.Tv)
                }
                // On a line of its own: the row above can already fill the screen (resume time, version, watchlist).
                if (d.extrasCount > 0) {
                    PillButton(Lang.s.extrasButton(d.extrasCount), { fromExtras = true; nav.extras(d.id) },
                        Modifier.padding(top = 12.dp).focusRequester(extrasFocus), Icons.Outlined.VideoLibrary)
                }
            }
            if (file != null) item { TechInfo(file) }
            if (d.collection != null) item {
                PillButton(Lang.s.saga(d.collection), { nav.collection("saga:${d.collection}") })
            }
            val crew = crewChips(d)
            if (crew.isNotEmpty()) item {
                PeopleRow(if (d.type == "show") Lang.s.roleCreator else Lang.s.crew, crew, nav, 1, personKey, personFocus,
                    onOpen = { personKey = it; fromExtras = false })
            }
            val cast = castChips(d)
            if (cast.isNotEmpty()) item {
                PeopleRow("Cast", cast, nav, 2, personKey, personFocus, onOpen = { personKey = it; fromExtras = false })
            }
        }
    }
    if (pickVersion) {
        VersionDialog(d.files, fileIndex, onPick = { fileIndex = it; pickVersion = false }, onDismiss = { pickVersion = false })
    }
    if (fromExtras && d.extrasCount > 0) RequestFocusOnce(extrasFocus, d.id, fallback = playFocus)
    else if (personKey != FocusMemory.NONE) RequestFocusOnce(personFocus, d.id, fallback = playFocus)
    else RequestFocusOnce(playFocus, d.id)
}

@Composable
private fun VersionDialog(files: List<MediaFile>, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    // No platform width cap: the rows (quality · length · size) need the full width to stay on one line.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(620.dp).background(pal.surface, CardShape).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(Lang.s.chooseVersion, style = MaterialTheme.typography.headlineSmall, color = pal.text)
            Spacer(Modifier.height(4.dp))
            files.forEachIndexed { i, f ->
                Tile({ onPick(i) }, Modifier.fillMaxWidth().let { if (i == current) it.focusRequester(first) else it },
                    focusedScale = 1.02f, container = if (i == current) pal.surfaceHigh else pal.surface) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.edition ?: Lang.s.version(i + 1), color = pal.text, style = MaterialTheme.typography.titleMedium)
                            // Editions differ most in length (Theatrical vs Final Cut): show it next to size and quality.
                            val runtime = f.info.durationMs.takeIf { it > 0 }?.let { formatRuntime(((it + 30_000) / 60_000).toInt()) }
                            Text(listOfNotNull(f.info.badges.joinToString(" · ").ifEmpty { null }, runtime,
                                String.format(Lang.locale, "%.1f GB", f.size / 1e9)).joinToString("  ·  "),
                                color = pal.muted, fontSize = 13.sp, fontFamily = Sans)
                        }
                        if (i == current) Icon(Icons.Default.Check, null, tint = pal.accent)
                    }
                }
            }
        }
    }
    RequestFocusOnce(first)
}

@Composable
private fun TechInfo(file: MediaFile) {
    val i = file.info
    Column(
        Modifier.padding(top = 12.dp).widthIn(max = 1000.dp).background(pal.surface.copy(alpha = 0.82f), CardShape)
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        i.video?.let { v ->
            val dv = v.dv?.let { " · Dolby Vision P${it.profile}" + if (it.el) Lang.s.dualLayer else "" } ?: ""
            val hdr = v.hdr.filter { it != "DV" }.joinToString(" ")
            InfoLine("Video", listOfNotNull(
                codecName(v.codec), v.bitDepth?.let { "$it-bit" }, if (v.width != null) "${v.width}×${v.height}" else null,
                v.fps?.let { String.format(Lang.locale, "%.3f fps", it).replace(",000", "").replace(".000", "") }, hdr.ifEmpty { "SDR" },
            ).joinToString(" · ") + dv)
        }
        val main = i.audio.filterNot { it.commentary }
        if (main.isNotEmpty()) InfoLine("Audio", main.joinToString("   ·   ") { "${it.label} ${langName(it.lang)}" })
        val subs = i.subs.map { Lang.s.subtitleTrack(langName(it.lang), it.forced, external = false) } +
            file.externalSubs.map { Lang.s.subtitleTrack(langName(it.lang), it.forced, external = true) }
        if (subs.isNotEmpty()) InfoLine(Lang.s.subtitles, subs.distinct().joinToString(", "))
        InfoLine("File", String.format(Lang.locale, "%.1f GB", file.size / 1e9) + (i.bitrate?.let { "  ·  ${it / 1_000_000} Mb/s" } ?: "") +
            "  ·  ${file.name}")
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(label, color = pal.accent, fontSize = 13.sp, fontFamily = Sans, fontWeight = FontWeight.Bold,
            modifier = Modifier.width(110.dp))
        Text(value, color = pal.text.copy(alpha = 0.9f), fontSize = 13.sp, fontFamily = Sans, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

fun codecName(c: String?) = when (c) {
    "hevc" -> "HEVC"; "h264" -> "AVC"; "av1" -> "AV1"; "vp9" -> "VP9"; "mpeg2video" -> "MPEG-2"
    "vc1" -> "VC-1"; null -> "?"; else -> c.uppercase()
}

