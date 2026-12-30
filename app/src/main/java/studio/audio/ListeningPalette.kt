package studio.audio

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** Scope the optional artwork tint to the listening page. It never writes over
 * either of the user's saved palettes or changes the editor's visual settings. */
@Composable
internal fun ListeningPalette(vm: StudioViewModel, content: @Composable () -> Unit) {
    val appearance = LocalAppearance.current
    val enabled = appearance.coverTint && !LocalVisualMode.current.simple
    val parent = MaterialTheme.colorScheme
    val artwork = vm.artwork
    val hue = when {
        !enabled -> null
        artwork.bitmap != null -> artwork.hue
        else -> {
            val seed = vm.currentTrackUri ?: vm.source?.name.orEmpty()
            remember(seed) { coverHue(coverHash(seed)) }
        }
    }
    val colors = remember(parent, appearance.dark, hue) {
        if (hue == null) parent else parent.fromCover(hue, appearance.dark)
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private fun ColorScheme.fromCover(hue: Float, dark: Boolean): ColorScheme {
    val accent = Color.hsl(hue, if (dark) .76f else .69f, if (dark) .75f else .36f)
        .contrasting(!dark, .089f, .52f)
    val color = Color.hsl(hue, .69f, if (dark) .34f else .67f)
    fun tint(alpha: Float) = color.copy(alpha).compositeOver(surface)
        .contrasting(dark, .058f, .74f)
    val ink = if (dark) Color.Black else Color.White
    val panel = tint(.14f)
    val high = accent.copy(.16f).compositeOver(panel)
    return copy(
        primary = accent, onPrimary = ink, primaryContainer = high,
        secondary = accent, onSecondary = ink, secondaryContainer = high,
        surface = panel, background = panel, surfaceVariant = tint(.25f),
        surfaceContainerLowest = tint(.07f), surfaceContainerLow = panel,
        surfaceContainer = tint(.19f), surfaceContainerHigh = tint(.23f), surfaceContainerHighest = high
    )
}
