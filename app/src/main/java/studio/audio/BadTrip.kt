package studio.audio

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

// A single phase comes from the same audio-driven clock as the GL scene.
// Only draw callbacks read the changing value. Typography, layout, the
// colour scheme and the editor's cached waveform geometry stay untouched.
internal val LocalTripPhase = staticCompositionLocalOf<FloatState?> { null }
internal val Appearance.tripInk get() = if (dark) Color.Black else Color.White

internal fun tripPhase(seconds: Double, mid: Float, beat: Float): Float {
    val time = seconds * VisualStyle.BAD_TRIP.presets.first().speed / 6.0
    val hue = 30.0 * time / (2.0 * PI) + .094 * sin(13.0 * time) + .065 * mid + .044 * beat
    return (hue - floor(hue)).toFloat()
}

// Each stop keeps the same text polarity throughout the cycle.
private val tripLights = intArrayOf(
    0xff34f5ff.toInt(), 0xff679aff.toInt(), 0xffc077ff.toInt(), 0xffff57c1.toInt(),
    0xffff703b.toInt(), 0xffffdf28.toInt(), 0xffacff34.toInt(), 0xff29ffa5.toInt(), 0xff34f5ff.toInt()
)
private val tripInks = intArrayOf(
    0xff006481.toInt(), 0xff183fc2.toInt(), 0xff6619bb.toInt(), 0xffac0066.toInt(),
    0xffb82436.toInt(), 0xff97480b.toInt(), 0xff40700d.toInt(), 0xff006948.toInt(), 0xff006481.toInt()
)

internal fun tripColor(phase: Float, dark: Boolean): Color {
    val stops = if (dark) tripLights else tripInks
    val x = (phase - floor(phase)) * (stops.size - 1)
    val i = x.toInt().coerceAtMost(stops.lastIndex - 1)
    return androidx.compose.ui.graphics.lerp(Color(stops[i]), Color(stops[i + 1]), x - i)
}

// Reuse the same gradient and translate its colour stops on each vsync.
internal class TripGradient(width: Float, dark: Boolean, rise: Float = 0f) {
    private val period = width.coerceAtLeast(1f)
    private val shader = LinearGradient(0f, 0f, period, rise,
        if (dark) tripLights else tripInks, null, Shader.TileMode.REPEAT)
    private val brush = ShaderBrush(shader)
    private val matrix = Matrix()
    private val slope = rise

    fun at(phase: Float): ShaderBrush {
        matrix.setTranslate(-period * phase, -slope * phase)
        shader.setLocalMatrix(matrix)
        return brush
    }
}

internal fun Modifier.tripFill(
    clock: FloatState?, dark: Boolean, shape: Shape, offset: Float = 0f, opacity: Float = 1f
): Modifier {
    if (clock == null) return this
    return graphicsLayer().drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val gradient = TripGradient(size.width * 2.15f, dark, size.height * .48f)
        onDrawBehind {
            drawOutline(outline, gradient.at(clock.floatValue + offset), opacity)
        }
    }
}

internal fun Modifier.tripRim(
    clock: FloatState?, a: Appearance, bar: Boolean, dock: Boolean
): Modifier {
    if (clock == null || !a.borders) return this
    return drawWithCache {
        val thickness = if (a.liquidGlass) 1.2.dp.toPx() else 1.dp.toPx()
        val inset = thickness * .5f
        val area = Size((size.width - thickness).coerceAtLeast(0f), (size.height - thickness).coerceAtLeast(0f))
        val curve = if (dock) area.minDimension * .5f else (a.radius.dp.toPx() - inset).coerceAtLeast(0f)
        val stroke = Stroke(thickness)
        val offset = if (bar) .12f else size.height / 780.dp.toPx()
        val gradient = TripGradient(size.width * 1.03f, a.dark, min(size.width, size.height) * .52f)
        onDrawWithContent {
            drawContent()
            val rim = gradient.at(clock.floatValue + offset)
            if (bar && !dock) {
                val y = size.height - inset
                drawLine(rim, Offset(0f, y), Offset(size.width, y), thickness, alpha = .64f)
            } else {
                drawRoundRect(rim, Offset(inset, inset), area, CornerRadius(curve),
                    alpha = if (a.liquidGlass) .88f else .70f, style = stroke)
            }
        }
    }.graphicsLayer()
}

// The small swatch uses the same moving colour stops as the controls.
// It needs neither a bitmap nor a second GL surface.
@Composable
internal fun TripSwatch(modifier: Modifier, dark: Boolean) {
    val shared = LocalTripPhase.current
    val a = LocalAppearance.current
    var visible by remember { mutableStateOf(false) }
    val preview = if (shared == null && visible && a.animations && !LocalVisualMode.current.simple) {
        rememberInfiniteTransition(label = "Bad Trip").animateFloat(
            0f, 1f, infiniteRepeatable(tween(a.duration(1400), easing = LinearEasing)), label = "RGB"
        )
    } else null
    Box(modifier.onVisibilityChanged(minFractionVisible = 0f) { visible = it }.graphicsLayer { clip = true }.drawWithCache {
        val w = size.width
        val h = size.height
        val gradient = TripGradient(w, true)
        val ribbon = Path().apply {
            moveTo(-.22f * w, .42f * h)
            cubicTo(.13f * w, -.72f * h, .42f * w, 1.74f * h, 1.19f * w, .22f * h)
        }
        val light = Stroke(h * .16f)
        val outline = Stroke(1.5.dp.toPx())
        val glow = Stroke(h * .36f)
        onDrawBehind {
            val phase = shared?.floatValue ?: preview?.value ?: 0f
            drawRect(if (dark) Color(0xff09081a) else Color(0xffeee5ff))
            rotate(-23f) {
                drawPath(ribbon, gradient.at(phase), style = glow, alpha = .32f)
                drawPath(ribbon, gradient.at(phase), style = light)
            }
            rotate(206f) {
                drawPath(ribbon, gradient.at(phase + .44f), style = glow, alpha = .21f)
                drawPath(ribbon, gradient.at(phase + .44f), style = outline)
            }
        }
    })
}
