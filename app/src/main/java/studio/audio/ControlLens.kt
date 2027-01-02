package studio.audio

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import kotlin.math.min

internal data class RailColors(
    val low: Color, val high: Color, val bed: Color,
    val speed: Boolean = false, val toggle: Boolean = false, val trip: Boolean = false
)

/** The shader is confined to the control, with no background capture or offscreen layer.
 * The scene underneath is rendered by the existing panel pass. */
internal class ControlLens(private val appearance: Appearance, private val native: NativeLens?, val slot: SceneLens?) {
    private var cap: Path? = null
    private var spectrum: TripGradient? = null
    private var spectrumWidth = 0f

    fun draw(
        scope: DrawScope, tint: Color, x: Float = scope.center.x, width: Float = scope.size.width,
        height: Float = scope.size.height, radius: Float = min(width, height) * .5f,
        lift: Float = 0f,
        track: RailColors? = null, start: Float = 0f, thickness: Float = 0f, fraction: Float = 0f,
        shimmer: Float = -1f
    ) = with(scope) {
        val corner = radius.coerceIn(0f, min(width, height) * .5f)
        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
        slot?.shape(if (rtl) size.width - x else x, center.y, width, height, corner, lift)
        if (native != null && Build.VERSION.SDK_INT >= 33 && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            native.draw(this, appearance, tint, x, width, height, corner, lift,
                track, start, thickness, fraction, shimmer)
            return@with
        }

        // Android 8–12 and software canvases keep the same hit area and gestures.
        val w = size.width
        val y = center.y
        if (track != null) {
            val r = thickness * .5f
            val end = w - start
            val full = Size(end - start + thickness, thickness)
            if (track.toggle) {
                val path = cap ?: Path().also { cap = it }
                path.rewind()
                path.addRoundRect(RoundRect(x - width * .5f, y - height * .5f,
                    x + width * .5f, y + height * .5f, CornerRadius(corner)))
                clipPath(path, ClipOp.Difference) {
                    drawRoundRect(track.bed, Offset(start - r, y - r), full, CornerRadius(r))
                }
                val inside = r * (1f - .0016f * appearance.glassDepth.coerceAtMost(160))
                clipPath(path) {
                    drawRoundRect(track.bed, Offset(start - inside, y - inside),
                        Size(end - start + 2f * inside, 2f * inside), CornerRadius(inside))
                }
            } else drawRoundRect(track.bed, Offset(start - r, y - r), full, CornerRadius(r))
            val span = (end - start) * fraction
            if (track.speed && span > 0f) {
                drawSpeedFill(track, start, span, r, fraction, shimmer)
            } else if (track.trip && span > 0f) {
                if (spectrumWidth != w) {
                    spectrumWidth = w
                    spectrum = TripGradient(w * 1.2f, appearance.dark)
                }
                spectrum?.let {
                    drawRoundRect(it.at(shimmer), Offset(start - r, y - r), Size(span + thickness, thickness), CornerRadius(r))
                }
            } else if (span > 0f) {
                val gradient = Brush.horizontalGradient(listOf(track.low, track.high), start, end)
                drawRoundRect(gradient, Offset(start - r, y - r), Size(span + thickness, thickness), CornerRadius(r))
                if (shimmer in 0f..fraction) {
                    val shine = start + (end - start) * shimmer
                    val length = min(span, 38f * density)
                    drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(.18f), Color.Transparent),
                        shine - length, shine + length), Offset(start - r, y - r), Size(span + thickness, thickness), CornerRadius(r))
                }
            }
        }
        val left = x - width * .5f
        val top = y - height * .5f
        val size = Size(width, height)
        val position = Offset(left, top)
        val corners = CornerRadius(corner)
        val gleam = appearance.glassHighlights * .01f
        drawRoundRect(tint, position, size, corners)
        val dye = track?.high ?: rgb(appearance.palette.accent)
        val glint = lerp(dye, Color.White, .73f)
        val edge = Brush.linearGradient(
            0f to glint.copy(.78f * gleam), .17f to dye.copy(.28f * gleam),
            .46f to Color.Transparent, .76f to dye.copy(.14f * gleam),
            1f to glint.copy(.63f * gleam), start = position, end = position + Offset(width, height))
        drawRoundRect(edge, position, size, corners, style = Stroke(density))
    }
}

@RequiresApi(33)
internal class NativeLens(private val assets: android.content.res.AssetManager) {
    private fun read(name: String) = assets.open("visuals/$name.agsl").bufferedReader().use { it.readText() }
    private val program = RuntimeShader(read("control-lens"))
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    private fun color(name: String, value: Color) {
        program.setFloatUniform(name, value.red, value.green, value.blue, value.alpha)
    }

    fun draw(
        scope: DrawScope, a: Appearance, tint: Color, x: Float, width: Float, height: Float,
        radius: Float, lift: Float, track: RailColors?,
        start: Float, thickness: Float, fraction: Float, shimmer: Float
    ) {
        val dp = scope.density
        program.setFloatUniform("box", x, scope.center.y, width * .5f, height * .5f)
        program.setFloatUniform("shape", radius, dp, if (track == null && a.iridescentGlass) 1f else 0f)
        program.setFloatUniform("optics", a.glassDepth * .01f, a.glassDispersion * .01f,
            a.glassHighlights * .01f, lift)
        color("tint", tint)
        program.setFloatUniform("rail", start, scope.size.width - start, thickness * .5f, fraction)
        if (track != null) {
            color("low", track.low)
            color("high", track.high)
            color("bed", track.bed)
            program.setFloatUniform("phase", shimmer)
            program.setFloatUniform("railKind", when {
                track.toggle -> 2f
                track.speed && track.trip -> -3f
                track.speed -> 1f
                track.trip -> if (a.dark) -1f else -2f
                else -> 0f
            })
        }
        paint.shader = program
        val canvas = scope.drawContext.canvas.nativeCanvas
        if (track != null) {
            canvas.drawRect(0f, 0f, scope.size.width, scope.size.height, paint)
        } else {
            val pad = dp * 4f
            canvas.drawRect(x - width * .5f - pad, scope.center.y - height * .5f - pad,
                x + width * .5f + pad, scope.center.y + height * .5f + pad, paint)
        }
    }
}

// Hardware canvas records immutable paint snapshots. Reuse a single program
// on the drawing thread, even while the list recycles and reorders controls.
internal val LocalLensProgram = staticCompositionLocalOf<NativeLens?> { null }

@Composable
internal fun rememberLensProgram(enabled: Boolean): NativeLens? {
    if (!enabled) return null
    val context = LocalContext.current
    return remember(context) {
        if (Build.VERSION.SDK_INT < 33) null else try {
            NativeLens(context.assets)
        } catch (error: Exception) {
            android.util.Log.w("ControlLens", "Using canvas optics", error)
            null
        }
    }
}

@Composable
internal fun rememberControlLens(project: Boolean = true): ControlLens {
    val style = LocalAppearance.current
    val native = LocalLensProgram.current
    val scene = LocalGlassPanes.current
    val owner = androidx.compose.ui.platform.LocalView.current
    val dp = androidx.compose.ui.platform.LocalDensity.current.density
    // A modal sheet has a different coordinate system from the main window.
    val projected = project && (scene.owner === owner || LocalGlassSheet.current === owner)
    val slot = remember(scene, owner, dp, projected) { if (projected) SceneLens(scene, dp) else null }
    return remember(style, native, slot) { ControlLens(style, native, slot) }
}
