package it.filmografo.tv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.filmografo.tv.Graph
import it.filmografo.tv.data.ScanStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Aggiorna" on the library tabs: asks the server to scan the NAS folders, waits for that scan to end,
 * reloads the screens and says how many new titles it found. Lives outside any screen, so switching tabs
 * while it runs doesn't cancel it.
 */
object LibraryRefresh {
    data class Notice(val title: String, val detail: String? = null, val busy: Boolean = false, val failed: Boolean = false)

    private val scope = MainScope()
    private var hideJob: Job? = null

    var running by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set
    /** Bumped when a refresh ends: library screens add it to their load keys, so they reload. */
    var generation by mutableIntStateOf(0)
        private set

    /** Reload the library screens without a scan (the app's language changed: the server's text changes with it). */
    fun reload() { generation++ }

    fun start() {
        if (running) return
        running = true
        hideJob?.cancel()
        notice = Notice(Lang.s.lookingForNew, busy = true)
        scope.launch {
            notice = try {
                summary(awaitScan())
            } catch (e: Exception) {
                Notice(Lang.s.refreshFailed, e.message, failed = true)
            }
            running = false
            generation++
            hideJob = scope.launch { delay(6000); notice = null }
        }
    }

    private suspend fun awaitScan(): ScanStatus {
        val id = Graph.api.scan()
        val started = System.currentTimeMillis()
        var sawRunning = false
        while (true) {
            delay(1000)
            val s = Graph.api.scanStatus()
            sawRunning = sawRunning || s.running
            if (!s.running && s.scanId >= id) return s
            // The server restarted (its scan ids start again from 0): don't wait forever.
            if (!s.running && !sawRunning && System.currentTimeMillis() - started > 20_000) return s.copy(
                newMovies = 0, newShows = 0, newEpisodes = 0)
        }
    }

    private fun summary(s: ScanStatus): Notice {
        val t = Lang.s
        val parts = listOfNotNull(
            s.newMovies.takeIf { it > 0 }?.let(t::newMovies),
            s.newShows.takeIf { it > 0 }?.let(t::newShows),
            s.newEpisodes.takeIf { it > 0 }?.let(t::newEpisodes),
        )
        return if (parts.isEmpty()) Notice(t.libraryUpdated, t.nothingNew)
        else Notice(t.libraryUpdated, parts.joinToString("  ·  "))
    }
}

@Composable
fun RefreshButton(modifier: Modifier = Modifier) {
    PillButton(if (LibraryRefresh.running) Lang.s.refreshing else Lang.s.refresh, { LibraryRefresh.start() }, modifier,
        Icons.Outlined.Refresh)
}

/** Small card in the bottom-right corner with the refresh result; it goes away on its own. */
@Composable
fun RefreshNotice() {
    val n = LibraryRefresh.notice
    Box(Modifier.fillMaxSize().padding(end = 48.dp, bottom = 40.dp), contentAlignment = Alignment.BottomEnd) {
        AnimatedVisibility(n != null,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 2 },
            exit = fadeOut(tween(250)) + slideOutVertically(tween(250)) { it / 2 }) {
            // Keep the last notice on screen while it fades out.
            var shown by androidx.compose.runtime.remember { mutableStateOf(n) }
            if (n != null) shown = n
            val s = shown ?: return@AnimatedVisibility
            Row(
                Modifier.widthIn(min = 300.dp, max = 520.dp).background(pal.surfaceHigh, CardShape)
                    .padding(horizontal = 22.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (s.busy) LoadingDots(Modifier.padding(horizontal = 2.dp))
                else Icon(if (s.failed) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle, null,
                    tint = pal.accent, modifier = Modifier.size(26.dp))
                Column {
                    Text(s.title, color = pal.text, style = MaterialTheme.typography.titleMedium)
                    s.detail?.let { Text(it, color = pal.muted, style = MaterialTheme.typography.bodyMedium, maxLines = 2) }
                }
            }
        }
    }
}
