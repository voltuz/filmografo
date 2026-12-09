package it.filmografo.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import it.filmografo.tv.Graph
import it.filmografo.tv.R

/** The two looks the user can pick in Impostazioni → Aspetto. */
@Immutable
data class Palette(
    val id: String,
    val bg: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val watched: Color,
) {
    /** Shown in Settings, in the app's language. */
    val name: String get() = if (id == "antracite") Lang.s.themeAntracite else Lang.s.themeEspresso
    val accentSoft get() = accent.copy(alpha = 0.16f)
    val hairline get() = text.copy(alpha = 0.10f)
}

val Espresso = Palette(
    id = "espresso",
    bg = Color(0xFF17120F), surface = Color(0xFF221B16), surfaceHigh = Color(0xFF2E251F),
    text = Color(0xFFF3E9DC), muted = Color(0xFFB3A596),
    accent = Color(0xFFD98A5F), onAccent = Color(0xFF1B120D), watched = Color(0xFF9DB48A),
)

val Antracite = Palette(
    id = "antracite",
    bg = Color(0xFF141312), surface = Color(0xFF1E1C1A), surfaceHigh = Color(0xFF2A2724),
    text = Color(0xFFF1ECE4), muted = Color(0xFFA8A196),
    accent = Color(0xFFE8A84A), onAccent = Color(0xFF17120A), watched = Color(0xFF9DB48A),
)

val Palettes = listOf(Espresso, Antracite)
fun paletteFor(id: String?) = Palettes.firstOrNull { it.id == id } ?: Espresso

/** Current theme, observable: Settings changes it and every screen recomposes in place. */
object ThemeState {
    var id by mutableStateOf(Espresso.id)
        private set

    fun load() { id = Graph.prefs.theme }
    fun set(newId: String) { Graph.prefs.theme = newId; id = newId }
}

val LocalPalette = staticCompositionLocalOf { Espresso }

/** Shorthand used by every screen. */
val pal: Palette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

private fun fraunces(weight: Int) = Font(
    R.font.fraunces, FontWeight(weight),
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight), FontVariation.Setting("SOFT", 100f), FontVariation.Setting("opsz", 72f),
    ),
)

private fun nunito(weight: Int) = Font(
    R.font.nunito, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Soft editorial serif for titles. */
val Serif = FontFamily(fraunces(400), fraunces(500), fraunces(600))

/** Rounded, friendly sans for everything else. */
val Sans = FontFamily(nunito(400), nunito(600), nunito(700), nunito(800))

private fun typography(): Typography {
    val d = Typography()
    fun TextStyle.serif(w: Int, size: Int) = copy(fontFamily = Serif, fontWeight = FontWeight(w), fontSize = size.sp,
        lineHeight = (size * 1.15).sp, letterSpacing = (-0.01).em)
    fun TextStyle.sans(w: Int = 400) = copy(fontFamily = Sans, fontWeight = FontWeight(w))
    return Typography(
        displayLarge = d.displayLarge.serif(500, 54),
        displayMedium = d.displayMedium.serif(500, 46),
        displaySmall = d.displaySmall.serif(500, 40),
        headlineLarge = d.headlineLarge.serif(500, 34),
        headlineMedium = d.headlineMedium.serif(500, 30),
        headlineSmall = d.headlineSmall.serif(500, 24),
        titleLarge = d.titleLarge.serif(500, 22),
        titleMedium = d.titleMedium.sans(700),
        titleSmall = d.titleSmall.sans(700),
        bodyLarge = d.bodyLarge.sans(),
        bodyMedium = d.bodyMedium.sans(),
        bodySmall = d.bodySmall.sans(),
        labelLarge = d.labelLarge.sans(700),
        labelMedium = d.labelMedium.sans(700),
        labelSmall = d.labelSmall.sans(700),
    )
}

@Composable
fun FilmografoTheme(palette: Palette = paletteFor(ThemeState.id), content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = palette.accent, onPrimary = palette.onAccent,
        primaryContainer = palette.accentSoft, onPrimaryContainer = palette.text,
        secondary = palette.accent, onSecondary = palette.onAccent,
        secondaryContainer = palette.surfaceHigh, onSecondaryContainer = palette.text,
        background = palette.bg, onBackground = palette.text,
        surface = palette.surface, onSurface = palette.text,
        surfaceVariant = palette.surfaceHigh, onSurfaceVariant = palette.muted,
        inverseSurface = palette.text, inverseOnSurface = palette.bg,
        border = palette.hairline, borderVariant = palette.hairline,
    )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = typography(), content = content)
    }
}
