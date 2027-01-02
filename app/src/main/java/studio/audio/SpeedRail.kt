package studio.audio

import android.animation.ValueAnimator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.*

// One full colour cycle per phase unit. Preserve phase on rate changes so
// even a jump made through the numeric editor never rewinds the animation.
internal fun speedFlow(fraction: Float): Float {
    val energy = fraction.coerceIn(0f, 1f).let { it * it }
    return .28f + energy * (.84f + .98f * energy)
}

@Composable
internal fun speedPhase(fraction: Float, a: Appearance, visible: Boolean): State<Float>? {
    val phase = remember { mutableFloatStateOf(0f) }
    val rate by rememberUpdatedState(speedFlow(fraction) * a.animationSpeed * .01f)
    val running = a.animations && fraction > 0f && ValueAnimator.areAnimatorsEnabled()
    // A cached slider may be composed for several screens before it is drawn.
    // Retain its phase but only subscribe to vsync while the rail is visible.
    LaunchedEffect(running, visible) {
        if (!running || !visible) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) * 1e-9f).coerceIn(0f, .1f)
            phase.floatValue = (phase.floatValue + rate * dt) % 24f
            last = now
        }
    }
    return phase.takeIf { running }
}

// Expressive keeps the Material handle, thumb gap and stop marker. Only
// the active part changes colour, isolated from the rest of the slider.
@Composable
internal fun Modifier.materialRail(
    fraction: Float, a: Appearance, rail: RailColors, trip: FloatState?, offset: Float
): Modifier {
    var visible by remember { mutableStateOf(false) }
    val phase = if (trip == null) speedPhase(fraction, a, visible) else null
    val track = if (trip == null) onVisibilityChanged(minFractionVisible = 0f) { visible = it } else this
    return track.graphicsLayer().drawWithCache {
        val spectrum = trip?.let { TripGradient(size.width * 1.2f, a.dark) }
        val width = (fraction * size.width - 8.dp.toPx()).coerceAtLeast(0f)
        val radius = size.height / 2f
        val outer = CornerRadius(min(radius, width / 2f))
        val inside = CornerRadius(min(4.dp.toPx(), width / 2f))
        val path = Path().apply {
            addRoundRect(RoundRect(Rect(0f, 0f, width, size.height), outer, inside, inside, outer))
        }
        onDrawBehind {
            if (width > 0f) {
                scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
                    if (spectrum != null) {
                        drawPath(path, spectrum.at(trip.floatValue + offset))
                    } else clipPath(path) {
                        drawSpeedFill(rail, 0f, width, radius, fraction, phase?.value ?: -1f)
                    }
                }
            }
        }
    }
}

// Software drawing and Android 8–12 use the same increasing speed, colour
// progression and sparkle positions. Every point stays inside the rail.
internal fun DrawScope.drawSpeedFill(
    rail: RailColors, start: Float, span: Float, r: Float, fraction: Float, phase: Float
) {
    val t = phase.coerceAtLeast(0f)
    val blend = ((fraction - .58f) / .40f).coerceIn(0f, 1f)
    val colors = List(13) { index ->
        val x = index / 12f
        val wave = .5f + .5f * cos((x - t) * (2f * PI.toFloat()))
        val hue = ((x * .80f - t + .74f + 24f) % 1f) * 360f
        val base = lerp(rail.low, rail.high, .10f + wave * .78f)
        val color = lerp(base, Color.hsv(hue, .69f, 1f), if (rail.trip) .84f + .16f * blend else blend)
        lerp(color, Color.White, .22f * wave.pow(4) * fraction)
    }
    val width = span + r * 2f
    drawRoundRect(Brush.horizontalGradient(colors, start - r, start + span + r),
        Offset(start - r, center.y - r), Size(width, 2f * r), CornerRadius(r))
    if (blend <= .25f || phase < 0f) return
    val count = (span / (16f * density)).toInt().coerceIn(1, 32)
    for (i in 0 until count) {
        val x = ((i / count.toFloat() + t * .5f) % 1f) * span
        val y = sin(11.62f * i + t * PI.toFloat()) * .50f * r
        val spark = .5f + .5f * cos(13.95f * i + t * 2f * PI.toFloat())
        val at = Offset(start + x, center.y + y)
        val ink = Color.White.copy(alpha = blend * (.4f + .58f * spark))
        drawCircle(ink, (.45f + spark * .85f) * density, at)
        if (spark > .56f) {
            val arm = 2.4f * density * spark
            drawLine(ink, at - Offset(arm, 0f), at + Offset(arm, 0f), density * .74f)
            drawLine(ink, at - Offset(0f, arm), at + Offset(0f, arm), density * .74f)
        }
    }
}
