package studio.audio

import android.animation.ValueAnimator
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Choreographer
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlin.math.*

/** Android RenderNode applies Y before X. Its camera distance is expressed in
 * 72-pixel units. The GL vertex shader uses the same projection in dp. */
internal class PanelPose(val x: Float, y: Float) {
    private val yaw = -.118f * x
    private val pitch = .118f * y
    val rotationX = pitch * (180f / PI.toFloat())
    val rotationY = yaw * (180f / PI.toFloat())
    val shiftX = 4f * x
    val xx = cos(yaw)
    val yx = sin(pitch) * sin(yaw)
    val yy = cos(pitch)
    val px = yy * sin(yaw) / DISTANCE
    val py = -sin(pitch) / DISTANCE

    companion object {
        private const val DISTANCE = 860f
        val Flat = PanelPose(0f, 0f)
        fun camera(density: Float, width: Float, height: Float): Float {
            val extent = max(1f, max(width, height) / (380f * density))
            return DISTANCE / 72f * density * extent * extent
        }
    }
}

// Transparent texels around the cached border let Android interpolate it
// when rotated. The inverse inset outside the layer preserves the original
// constraints, pivot, touch bounds and size reported to the glass renderer.
private const val GUTTER_PX = 2
private fun Modifier.layerInset(px: Int): Modifier = layout { measurable, constraints ->
    val delta = 2 * px
    val child = measurable.measure(constraints.offset(-delta, -delta))
    layout(child.width + delta, child.height + delta) { child.place(px, px) }
}

// Read the sensor value only inside the layer block, never during layout.
internal fun Modifier.panelMotion(scene: GlassPanes): Modifier =
    layerInset(-GUTTER_PX).graphicsLayer {
        val pose = scene.pose
        translationX = pose.shiftX * density
        rotationX = pose.rotationX
        rotationY = pose.rotationY
        val margin = 2f * GUTTER_PX
        cameraDistance = PanelPose.camera(density, size.width - margin, size.height - margin)
        // Avoid allocating a texture when upright or for very tall containers.
        compositingStrategy = if (pose !== PanelPose.Flat && size.maxDimension <= 4096f &&
            size.width * size.height <= 2_500_000f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.layerInset(GUTTER_PX)

private class BackdropSensor(
    private val scene: GlassPanes,
    private val rotation: () -> Int,
    private val strength: () -> Float
) : SensorEventListener, Choreographer.FrameCallback {
    private val frames = Choreographer.getInstance()
    private var lastAcceleration = 0L
    private var ax = 0f
    private var ay = 0f
    private var az = 0f
    private var previous = 0L
    private var scheduled = false
    private var x = 0f
    private var y = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var closed = false

    override fun onSensorChanged(event: SensorEvent) {
        if (closed) return
        val values = event.values
        val gravity = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            // Low-pass the fallback sensor to suppress taps and brief shakes.
            val dt = (event.timestamp - lastAcceleration) * 1e-9f
            val k = if (lastAcceleration == 0L) 1f else 1f - exp(-dt.coerceAtLeast(0f) / .12f)
            if (!values[0].isFinite() || !values[1].isFinite() || !values[2].isFinite()) return
            ax += k * (values[0] - ax)
            ay += k * (values[1] - ay)
            az += k * (values[2] - az)
            lastAcceleration = event.timestamp
            ScreenGravity.from(ax, ay, az, rotation())
        } else ScreenGravity.from(values[0], values[1], values[2], rotation())
        scene.gravity = gravity
        val scale = strength()
        if (scale == 0f) return
        val tx = gravity.side * scale
        val ty = gravity.pitch * scale
        // At rest sensor noise is usually much smaller than one visible pixel.
        // Always allow a return to neutral, including after a display rotation.
        val recenter = tx == 0f && targetX != 0f || ty == 0f && targetY != 0f
        if (!recenter && max(abs(tx - targetX), abs(ty - targetY)) < .006f) return
        targetX = tx
        targetY = ty
        schedule()
    }

    private fun schedule() {
        if (scheduled || closed) return
        val settling = targetX == 0f && targetY == 0f && scene.pose !== PanelPose.Flat
        if (!settling && abs(targetX - x) + abs(targetY - y) < .002f) return
        scheduled = true
        frames.postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        if (closed) return
        val dt = if (previous == 0L) .016f else ((frameTimeNanos - previous) * 1e-9f).coerceIn(.001f, .033f)
        previous = frameTimeNanos
        val blend = 1f - exp(-dt / .078f)
        x += (targetX - x) * blend
        y += (targetY - y) * blend
        if (abs(targetX - x) + abs(targetY - y) < .002f) {
            x = targetX
            y = targetY
        }
        scene.move(if (x == 0f && y == 0f) PanelPose.Flat else PanelPose(x, y))
        schedule()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun close() {
        closed = true
        frames.removeFrameCallback(this)
        scene.gravity = ScreenGravity.Upright
        scene.move(PanelPose.Flat)
    }
}

@Composable
internal fun BackdropMotion(appearance: Appearance) {
    val tilt = appearance.tiltActive && ValueAnimator.areAnimatorsEnabled()
    if (!tilt && !(appearance.particles && appearance.particleStyle.followsGravity)) return
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scene = LocalGlassPanes.current
    val strength by rememberUpdatedState(if (tilt) appearance.parallax * .01f else 0f)
    LaunchedEffect(lifecycle, scene, view, tilt) {
        val sensors = view.context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val listener = BackdropSensor(scene, { view.display?.rotation ?: Surface.ROTATION_0 }, { strength })
            if (!sensors.registerListener(listener, sensor, if (tilt) 16_000 else 50_000)) return@repeatOnLifecycle
            try {
                awaitCancellation()
            } finally {
                sensors.unregisterListener(listener)
                listener.close()
            }
        }
    }
}
