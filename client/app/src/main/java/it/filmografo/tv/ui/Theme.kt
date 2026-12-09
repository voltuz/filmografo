package it.filmografo.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

val Gold = Color(0xFFE2A33B)
val Ink = Color(0xFF0E0D0C)
val Panel = Color(0xFF1C1A17)
val Paper = Color(0xFFF0EAE0)
val Muted = Color(0xFFA9A196)
val WatchedGreen = Color(0xFF7FB77E)

private val scheme = darkColorScheme(
    primary = Gold,
    onPrimary = Ink,
    secondary = Gold,
    onSecondary = Ink,
    background = Ink,
    onBackground = Paper,
    surface = Panel,
    onSurface = Paper,
    surfaceVariant = Color(0xFF2A2723),
    onSurfaceVariant = Muted,
    border = Color(0xFF3A362F),
)

@Composable
fun FilmografoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
