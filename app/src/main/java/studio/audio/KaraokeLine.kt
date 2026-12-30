package studio.audio

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit

/** Recompose at word changes, even when playback is at 120 Hz. Both the
 * selected span and tap targets follow the exact source clock, including reverse. */
@Composable
internal fun KaraokeLine(
    line: Cue, selected: Boolean, clock: State<Long>, correction: Int, font: TextUnit,
    seek: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (line.words.isEmpty()) {
        Text(line.text.ifBlank { "•••" }, fontSize = font, lineHeight = font * 1.21f,
            fontWeight = FontWeight.Bold, color = colors.onSurface)
        return
    }

    val singing by remember(line, selected, clock, correction) {
        derivedStateOf { if (selected) line.wordAt(clock.value - correction) else -1 }
    }
    val text = remember(line, singing, colors) {
        buildAnnotatedString {
            append(line.text)
            val word = line.words.getOrNull(singing) ?: return@buildAnnotatedString
            val end = line.words.getOrNull(singing + 1)?.start ?: line.text.length
            var last = end
            while (last > word.start && line.text[last - 1].isWhitespace()) last--
            if (last > word.start) {
                addStyle(SpanStyle(color = colors.primary, background = colors.primary.copy(.12f)), word.start, last)
            }
            if (end < line.text.length) {
                addStyle(SpanStyle(color = colors.onSurface.copy(.63f)), end, line.text.length)
            }
        }
    }
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val jump by rememberUpdatedState(seek)
    Text(text, fontSize = font, lineHeight = font * 1.21f,
        fontWeight = FontWeight.Bold, color = colors.onSurface,
        onTextLayout = { layout = it },
        modifier = Modifier.pointerInput(line) {
            detectTapGestures { point ->
                val offset = layout?.getOffsetForPosition(point) ?: return@detectTapGestures
                jump(line.timeAt(offset))
            }
        })
}
