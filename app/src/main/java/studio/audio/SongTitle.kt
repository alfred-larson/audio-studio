package studio.audio

import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

// Only overflowing lines move. A recycled row starts at the beginning of the
// new title. Playback state and decorative effects don't reset the scroll.
@Composable
internal fun SongTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    style: TextStyle = LocalTextStyle.current
) {
    key(text) {
        Text(
            text = text.replace('\n', ' ').replace('\r', ' '),
            modifier = modifier.basicMarquee(
                iterations = Int.MAX_VALUE,
                initialDelayMillis = 1400,
                repeatDelayMillis = 1200,
                spacing = MarqueeSpacing(36.dp),
                velocity = 34.dp
            ),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
            color = color, fontSize = fontSize, fontWeight = fontWeight,
            lineHeight = lineHeight, letterSpacing = letterSpacing, style = style
        )
    }
}
