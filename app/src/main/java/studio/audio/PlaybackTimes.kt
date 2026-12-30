package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Only the label is rescaled. The file's grid, cues and crop use source frames.
internal fun bpmTenths(original: Double?, rate: Double): Int? =
    original?.takeIf { it in BeatGrid.MIN..BeatGrid.MAX && rate in .25..2.0 }
        ?.let { (it * rate * 10).roundToInt() }

internal fun bpmNumber(tenths: Int) = "${tenths / 10}.${tenths % 10}"

// One shared clock in the editor and listening room. The font may not offer
// tabular figures, so cache its actual digits and place them in fixed cells.
// Elapsed time, end time and tempo have independent anchors. Their contents
// never participate in measuring the row, including while BPM is unknown.
@Composable
internal fun PlaybackTimes(
    vm: StudioViewModel,
    elapsed: String,
    end: String,
    style: TextStyle,
    endColor: Color,
    modifier: Modifier = Modifier,
    relativeFrame: () -> Long
) {
    val original = vm.originalBpm
    val bypass = vm.bypass
    val params = vm.params
    val sweep = remember(params, bypass) { if (bypass) null else SpeedSweep.active(params) }
    val frame by rememberUpdatedState(relativeFrame)
    val tenths by remember(original, sweep, params, bypass) {
        derivedStateOf {
            val rate = when {
                original == null || bypass -> 1.0
                sweep != null -> sweep.rateAt(sweep.phaseAt(frame().coerceAtLeast(0L)))
                else -> params[Param.SPEED]
            }
            bpmTenths(original, rate)
        }
    }
    val tempo = remember(tenths) { tenths?.let(::bpmNumber) }
    val density = LocalDensity.current
    val ink = LocalContentColor.current
    val accent = MaterialTheme.colorScheme.primary
    val measurer = rememberTextMeasurer(cacheSize = 14)
    val glyphs = remember(measurer, style) {
        "0123456789:.".associateWith { measurer.measure(it.toString(), style, maxLines = 1) }
    }
    val suffix = remember(measurer, style) { measurer.measure("BPM", style, maxLines = 1) }
    val height = with(density) { glyphs.getValue('0').size.height.toDp() }
    val digit = remember(glyphs) { ('0'..'9').maxOf { glyphs.getValue(it).size.width }.toFloat() }
    val dot = glyphs.getValue('.').size.width.toFloat()
    val colon = glyphs.getValue(':').size.width.toFloat()
    val minutes = max(end.indexOf(':'), elapsed.indexOf(':')).coerceAtLeast(1)
    val precision = if ('.' in end) 3 else 0
    val timeWidth = (minutes+2+precision)*digit + colon + if (precision > 0) dot else 0f
    val centerWidth = 4*digit + dot + .5f*digit + suffix.size.width
    val reading = if (tempo == null) "$elapsed   $end" else "$elapsed   $tempo BPM   $end"

    Canvas(modifier.fillMaxWidth().height(height).semantics { text = AnnotatedString(reading) }) {
        val scale = min(1f, size.width/(2*timeWidth + centerWidth + 2*digit))
        if (scale <= 0f) return@Canvas
        val width = size.width/scale
        val y = (size.height - suffix.size.height*scale)*.5f
        withTransform({ translate(0f, y); scale(scale, scale, Offset.Zero) }) {
            fun number(value: String, x: Float, color: Color) {
                var left = x
                for (ch in value) {
                    val glyph = glyphs[ch] ?: continue
                    val cell = if (ch in '0'..'9') digit else glyph.size.width.toFloat()
                    drawText(glyph, color, Offset(left + (cell-glyph.size.width)*.5f, 0f))
                    left += cell
                }
            }
            number(elapsed, (minutes - elapsed.indexOf(':'))*digit, ink)
            number(end, width-timeWidth+(minutes-end.indexOf(':'))*digit, endColor)
            if (tempo != null) {
                val x = (width-centerWidth)*.5f
                number(tempo, x + (5-tempo.length)*digit, accent)
                drawText(suffix, accent, Offset(x + centerWidth - suffix.size.width, 0f))
            }
        }
    }
}
