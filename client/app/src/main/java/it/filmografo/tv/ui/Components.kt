package it.filmografo.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card as CardData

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

/** Loads data when `key` changes; keeps showing the previous value while reloading. */
@Composable
fun <T> load(vararg keys: Any?, block: suspend () -> T): Load<T> {
    val state = produceState<Load<T>>(Load.Loading, *keys) {
        value = try { Load.Ok(block()) } catch (e: Exception) {
            if (value is Load.Ok) value else Load.Err(e)
        }
    }
    return state.value
}

@Composable
fun <T> Loaded(state: Load<T>, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Loading -> CenterText("Caricamento…")
        is Load.Err -> CenterText("Impossibile contattare il server.\n${state.error.message ?: ""}")
        is Load.Ok -> content(state.value)
    }
}

@Composable
fun CenterText(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Muted, style = MaterialTheme.typography.titleMedium)
    }
}

fun img(path: String?): String? = Graph.api.url(path)

private val cardShape = RoundedCornerShape(8.dp)

@Composable
private fun cardBorder() = CardDefaults.border(
    focusedBorder = Border(BorderStroke(3.dp, Gold), shape = cardShape),
)

/** Poster (2:3) card with title underneath. */
@Composable
fun PosterCard(
    card: CardData,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: androidx.compose.ui.unit.Dp = 150.dp,
    focusRequester: FocusRequester? = null,
    onFocus: (CardData) -> Unit = {},
) {
    Column(modifier.width(width)) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
                .onFocusChanged { if (it.isFocused) onFocus(card) },
            shape = CardDefaults.shape(cardShape),
            border = cardBorder(),
            scale = CardDefaults.scale(focusedScale = 1.06f),
        ) {
            Box(Modifier.fillMaxSize().background(Panel)) {
                if (card.poster != null) {
                    AsyncImage(model = img(card.poster), contentDescription = card.title,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(card.title, modifier = Modifier.align(Alignment.Center).padding(10.dp),
                        style = MaterialTheme.typography.titleSmall, color = Paper)
                }
                CardOverlays(card)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Paper)
        val sub = listOfNotNull(card.year?.toString(), card.episodeCount?.let { "$it episodi" }).joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, maxLines = 1, fontSize = 11.sp, color = Muted)
    }
}

/** Wide (16:9) card for episodes and "continue watching". */
@Composable
fun WideCard(
    card: CardData,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: androidx.compose.ui.unit.Dp = 260.dp,
    focusRequester: FocusRequester? = null,
    onFocus: (CardData) -> Unit = {},
) {
    Column(modifier.width(width)) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
                .onFocusChanged { if (it.isFocused) onFocus(card) },
            shape = CardDefaults.shape(cardShape),
            border = cardBorder(),
            scale = CardDefaults.scale(focusedScale = 1.05f),
        ) {
            Box(Modifier.fillMaxSize().background(Panel)) {
                val image = card.still ?: card.backdrop ?: card.poster
                if (image != null) {
                    AsyncImage(model = img(image), contentDescription = card.title,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                CardOverlays(card)
            }
        }
        Spacer(Modifier.height(6.dp))
        val title = if (card.isEpisode) card.showTitle ?: card.title else card.title
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Paper)
        val sub = if (card.isEpisode) "${card.episodeCode} · ${card.title}" else card.year?.toString().orEmpty()
        if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = Muted)
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.CardOverlays(card: CardData) {
    if (card.watched) {
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(WatchedGreen),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Check, contentDescription = "Visto", tint = Ink, modifier = Modifier.size(16.dp)) }
    }
    if (card.progress > 0f && !card.watched) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x99000000))) {
            Box(Modifier.fillMaxWidth(card.progress.coerceIn(0f, 1f)).height(4.dp).background(Gold))
        }
    }
}

@Composable
fun Badges(badges: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        badges.forEach { b ->
            val highlight = b.startsWith("DV") || b == "Atmos" || b == "DTS:X" || b.startsWith("HDR")
            Box(
                Modifier.clip(RoundedCornerShape(4.dp))
                    .background(if (highlight) Gold.copy(alpha = 0.18f) else Color(0x33FFFFFF))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(b, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (highlight) Gold else Paper)
            }
        }
    }
}

/** A titled horizontal row of cards. */
@Composable
fun MediaRow(
    title: String,
    items: List<CardData>,
    wide: Boolean = false,
    firstFocus: FocusRequester? = null,
    onFocus: (CardData) -> Unit = {},
    onClick: (CardData) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Paper,
            modifier = Modifier.padding(start = 48.dp, bottom = 10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(items, key = { it.id }) { c ->
                val fr = if (c == items.first()) firstFocus else null
                if (wide || c.isEpisode) WideCard(c, { onClick(c) }, focusRequester = fr, onFocus = onFocus)
                else PosterCard(c, { onClick(c) }, focusRequester = fr, onFocus = onFocus)
            }
        }
    }
}

/** Full-bleed backdrop with a dark gradient so text stays readable. */
@Composable
fun Backdrop(path: String?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (path != null) {
            AsyncImage(model = img(path), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(
            Brush.horizontalGradient(0f to Ink, 0.45f to Ink.copy(alpha = 0.85f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(0.4f to Color.Transparent, 1f to Ink)))
    }
}

@Composable
fun RequestFocusOnce(fr: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) { runCatching { fr.requestFocus() } }
}

fun formatTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun formatRuntime(min: Int?): String? = min?.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" }

val LANG_NAMES = mapOf(
    "ita" to "Italiano", "it" to "Italiano", "eng" to "Inglese", "en" to "Inglese", "fre" to "Francese",
    "fra" to "Francese", "fr" to "Francese", "ger" to "Tedesco", "deu" to "Tedesco", "de" to "Tedesco",
    "spa" to "Spagnolo", "es" to "Spagnolo", "jpn" to "Giapponese", "ja" to "Giapponese", "kor" to "Coreano",
    "ko" to "Coreano", "rus" to "Russo", "ru" to "Russo", "nor" to "Norvegese", "no" to "Norvegese",
    "nb" to "Norvegese", "chi" to "Cinese", "zho" to "Cinese", "zh" to "Cinese", "por" to "Portoghese",
    "pt" to "Portoghese", "dut" to "Olandese", "nl" to "Olandese", "swe" to "Svedese", "sv" to "Svedese",
    "dan" to "Danese", "da" to "Danese", "fin" to "Finlandese", "fi" to "Finlandese", "pol" to "Polacco",
    "pl" to "Polacco", "cze" to "Ceco", "ces" to "Ceco", "cs" to "Ceco", "gre" to "Greco", "ell" to "Greco",
    "el" to "Greco", "hun" to "Ungherese", "hu" to "Ungherese", "ara" to "Arabo", "ar" to "Arabo",
)

fun langName(code: String?): String = code?.let { LANG_NAMES[it.lowercase()] ?: it.uppercase() } ?: "Sconosciuta"
