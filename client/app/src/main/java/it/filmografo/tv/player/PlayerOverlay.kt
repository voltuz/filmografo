package it.filmografo.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.ui.Gold
import it.filmografo.tv.ui.Muted
import it.filmografo.tv.ui.Paper
import it.filmografo.tv.ui.img

@Composable
fun PlayerOverlay(ui: PlayerUi, onPlayNext: () -> Unit, onCancelNext: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (ui.loading && ui.error == null) {
            Column(Modifier.fillMaxSize().background(Color.Black), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(ui.title, style = MaterialTheme.typography.headlineSmall, color = Paper)
                Text("Caricamento…", color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
        ui.error?.let {
            Box(Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(10.dp)).padding(24.dp)) {
                Text(it, color = Paper, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (ui.showStats && ui.stats.isNotEmpty()) {
            Column(
                Modifier.align(Alignment.TopStart).padding(24.dp).background(Color(0xB3000000), RoundedCornerShape(8.dp))
                    .padding(14.dp).widthIn(max = 720.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                ui.stats.forEach { (k, v) ->
                    Row {
                        Text(k, color = Gold, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(150.dp))
                        Text(v, color = Paper, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        ui.upNext?.let { next ->
            val focus = remember { FocusRequester() }
            Row(
                Modifier.align(Alignment.BottomEnd).padding(40.dp).background(Color(0xE6141210), RoundedCornerShape(12.dp))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AsyncImage(img(next.still ?: next.backdrop), null, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(240.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)))
                Column(Modifier.width(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Prossimo episodio tra ${ui.countdown} s", color = Gold)
                    Text("${next.episodeCode} · ${next.title}", color = Paper, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Button(onClick = onPlayNext, modifier = Modifier.focusRequester(focus)) { Text("Riproduci ora") }
                        OutlinedButton(onClick = onCancelNext) { Text("Annulla") }
                    }
                }
            }
            LaunchedEffect(next.id) { runCatching { focus.requestFocus() } }
        }
    }
}
