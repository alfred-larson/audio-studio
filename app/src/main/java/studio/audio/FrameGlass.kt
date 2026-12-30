package studio.audio

import android.content.res.AssetManager
import android.graphics.BlendMode
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View
import androidx.annotation.RequiresApi

/**
 * Only the bare scene is produced asynchronously. Refraction is a render effect
 * on the texture's parent. The bounds and the UI are submitted to RenderThread
 * together even when the last GL frame is old (or completely static).
 */
@RequiresApi(33)
internal class FrameGlass(assets: AssetManager) {
    private val shader = RuntimeShader(assets.open("visuals/glass.agsl").bufferedReader().use { it.readText() })
    private val panels = FloatArray(16 * 4)
    private val clips = FloatArray(16 * 2)
    private val sharp by lazy { RenderEffect.createOffsetEffect(0f, 0f) }
    private var radius = 0f
    private var blurred: RenderEffect? = null

    fun apply(view: View, bounds: FloatArray, style: Appearance, pose: PanelPose) {
        if (bounds.size < 8 || bounds[0] <= 0f || bounds[1] <= 0f || view.width <= 0 || view.height <= 0) {
            view.setRenderEffect(null)
            return
        }
        val count = (bounds.size - 2) / 6
        bounds.copyInto(panels, 0, 2, 2 + count * 4)
        bounds.copyInto(clips, 0, 2 + count * 4)
        shader.setFloatUniform("layoutDp", bounds[0], bounds[1], style.radius.toFloat(), count.toFloat())
        shader.setFloatUniform("pixels", view.width / bounds[0], view.height / bounds[1])
        shader.setFloatUniform("panels", panels)
        shader.setFloatUniform("clips", clips)
        shader.setFloatUniform("lean", pose.shiftX, pose.shiftY, pose.px, pose.py)
        shader.setFloatUniform("unrotate", pose.inverseX, pose.inverseXY, pose.inverseY)
        if (style.liquidGlass) shader.setFloatUniform("optics", style.glassDepth * .01f,
            style.glassDispersion * .01f, style.glassHighlights * .0038f, style.glassRimWidth.toFloat())
        else shader.setFloatUniform("optics", 0f, 0f, 0f, 0f)

        // Blur the background once, then use the current frame's exact panel
        // shapes to composite it over the original. UI content is a sibling.
        val next = style.blurDp * minOf(view.width / bounds[0], view.height / bounds[1])
        if (radius != next) {
            radius = next
            blurred = if (next > 0) RenderEffect.createBlurEffect(next, next, Shader.TileMode.CLAMP) else null
        }
        val backdrop = blurred
        shader.setFloatUniform("masked", if (backdrop == null) 0f else 1f)
        val lens = RenderEffect.createRuntimeShaderEffect(shader, "scene")
        view.setRenderEffect(if (backdrop == null) lens else RenderEffect.createBlendModeEffect(
            sharp, RenderEffect.createChainEffect(lens, backdrop), BlendMode.SRC_OVER
        ))
    }
}
