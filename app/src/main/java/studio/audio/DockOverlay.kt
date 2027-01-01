package studio.audio

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

internal class DockOverlay {
    val origin = mutableStateOf(Offset.Zero)
    val parts = List(3) { mutableStateOf<DockOutline?>(null) }
}

internal data class DockOutline(val rect: Rect) {
    fun local(origin: Offset) = RoundRect(rect.translate(-origin), CornerRadius(rect.minDimension * .5f))
}

@RequiresApi(33)
private class DockLens(assets: android.content.res.AssetManager) {
    private val shader = android.graphics.RuntimeShader(
        assets.open("visuals/dock-content.agsl").bufferedReader().use { it.readText() }
    )
    private val pieces = FloatArray(12)

    fun effect(outlines: List<RoundRect>, top: Float, dp: Float, blur: Float, a: Appearance):
        androidx.compose.ui.graphics.RenderEffect {
        pieces.fill(0f)
        val reach = minOf(18f, a.glassRimWidth.toFloat()) * dp
        outlines.forEachIndexed { index, box ->
            val i = index * 4
            pieces[i] = box.left
            pieces[i + 1] = box.top - top
            pieces[i + 2] = box.right
            pieces[i + 3] = box.bottom - top
        }
        shader.setFloatUniform("pieces", pieces)
        shader.setFloatUniform("optics", reach, reach * .006f * a.glassDepth, dp * .039f * a.glassDispersion)
        val bend = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "editor")
        val combined = if (blur <= 0f) bend else android.graphics.RenderEffect.createChainEffect(bend,
            android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP))
        return combined.asComposeRenderEffect()
    }
}

// Reuse the list's display list. Only the small strip underneath the visible
// pieces gets a blur target. The gap is drawn directly and remains interactive.
@Composable
internal fun Modifier.dockUnderlay(dock: DockOverlay, inset: Dp): Modifier {
    val appearance = LocalAppearance.current
    if (inset <= 0.dp) return this
    val bars = WindowInsets.navigationBars
    val assets = LocalContext.current.assets
    val lens = remember(assets, appearance.liquidGlass) {
        if (!appearance.liquidGlass || Build.VERSION.SDK_INT < 33) null else try {
            DockLens(assets)
        } catch (error: Exception) {
            android.util.Log.w("DockLens", "Using blur only", error)
            null
        }
    }
    val refract = lens != null && appearance.glassRimWidth > 0 &&
        (appearance.glassDepth > 0 || appearance.glassDispersion > 0)
    val blur = appearance.liquidGlass && appearance.panelBlur > 0 && Build.VERSION.SDK_INT >= 31
    return onGloballyPositioned { dock.origin.value = it.positionInRoot() }.drawWithCache {
        val list = obtainGraphicsLayer()
        val radius = if (blur) appearance.blurDp * density else 0f
        val bandHeight = minOf(size.height.toInt(), inset.roundToPx() + (radius * 3f).toInt() + 2)
        val band = IntSize(size.width.toInt(), bandHeight)
        val top = size.height - bandHeight
        val start = size.height - inset.toPx() + DOCK_FADE_GAP.dp.toPx()
        val end = start + (inset.toPx() - DOCK_FADE_GAP.dp.toPx() -
            bars.getBottom(this)).coerceAtLeast(1f)
        val fade = Brush.verticalGradient(
            0f to Color.Black, .2f to Color.Black.copy(alpha = .896f),
            .4f to Color.Black.copy(alpha = .648f), .6f to Color.Black.copy(alpha = .352f),
            .8f to Color.Black.copy(alpha = .104f), 1f to Color.Transparent, startY = start, endY = end
        )
        val paint = Paint()
        val area = Rect(0f, top, size.width, size.height)
        val outlines = dock.parts.mapNotNull { it.value?.local(dock.origin.value) }
        val path = Path().apply { for (outline in outlines) addRoundRect(outline) }
        val blurred = if (!refract && !blur) null else obtainGraphicsLayer().apply {
            renderEffect = if (Build.VERSION.SDK_INT >= 33 && refract)
                lens.effect(outlines, top, density, radius, appearance)
            else BlurEffect(radius, radius)
        }
        onDrawWithContent {
            if (path.isEmpty || bandHeight == 0) {
                drawContent()
            } else {
                list.record { this@onDrawWithContent.drawContent() }
                clipRect(bottom = top) { drawLayer(list) }
                // Alpha-mask just this strip, never the moving background or
                // the dock itself. A transparent pixel reveals the real scene.
                clipRect(top = top) {
                    drawContext.canvas.withSaveLayer(area, paint) {
                        if (blurred == null) drawLayer(list) else {
                            clipPath(path, ClipOp.Difference) { drawLayer(list) }
                            blurred.record(size = band) { translate(top = -top) { drawLayer(list) } }
                            clipPath(path) { translate(top = top) { drawLayer(blurred) } }
                        }
                        drawRect(fade, area.topLeft, area.size, blendMode = BlendMode.DstIn)
                    }
                }
            }
        }
    }
}
