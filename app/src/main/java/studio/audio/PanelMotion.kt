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
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlin.math.*

/** Android RenderNode applies Y before X. Its camera distance is expressed in
 * 72-pixel units. The GL vertex shader uses the same projection in dp. */
internal class PanelPose(x: Float, y: Float) {
    private val yaw = -.118f * x
    private val pitch = .118f * y
    val rotationX = pitch * (180f / PI.toFloat())
    val rotationY = yaw * (180f / PI.toFloat())
    val shiftX = 4f * x
    val shiftY = 3f * y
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

// Read the shared sensor value only in the layer block. Android can transform
// the recorded panel without replaying the editor's text, clipping and sliders
// into a perspective Canvas every time the sensor moves.
internal fun Modifier.panelMotion(scene: GlassPanes): Modifier = graphicsLayer {
    val pose = scene.pose
    translationX = pose.shiftX * density
    translationY = pose.shiftY * density
    rotationX = pose.rotationX
    rotationY = pose.rotationY
    cameraDistance = PanelPose.camera(density, size.width, size.height)
    // Keep very tall scrolling containers out of the texture cache.
    if (size.maxDimension <= 4096f && size.width * size.height <= 2_500_000f) {
        compositingStrategy = CompositingStrategy.Offscreen
    }
}

/** Capture the normal of the screen in the phone's initial reference frame.
 * This handles yaw even when gravity is unchanged. */
internal class RelativeTilt {
    private val baseline = FloatArray(9)
    private var reference = false
    private var orientation = -1
    var x = 0f
        private set
    var y = 0f
        private set

    fun read(values: FloatArray, rotation: Int, vector: Boolean) {
        if (values.any { !it.isFinite() }) return
        if (!reference || rotation != orientation) {
            values.copyInto(baseline, endIndex = if (vector) 9 else 3)
            reference = true
            orientation = rotation
            x = 0f
            y = 0f
            return
        }
        val dx: Float
        val dy: Float
        if (vector) {
            dx = baseline[0] * values[2] + baseline[3] * values[5] + baseline[6] * values[8]
            dy = baseline[1] * values[2] + baseline[4] * values[5] + baseline[7] * values[8]
        } else {
            dx = (baseline[0] - values[0]) / SensorManager.GRAVITY_EARTH
            dy = (baseline[1] * values[2] - baseline[2] * values[1]) /
                (SensorManager.GRAVITY_EARTH * SensorManager.GRAVITY_EARTH)
        }
        // Ignore small movements around neutral, then ease into the limit.
        val length = sqrt(dx * dx + dy * dy)
        val amount = ((length - .015f) / .42f).coerceIn(0f, 1f) / max(.015f, length)
        when (rotation) {
            Surface.ROTATION_90 -> { x = dy * amount; y = dx * amount }
            Surface.ROTATION_180 -> { x = -dx * amount; y = dy * amount }
            Surface.ROTATION_270 -> { x = -dy * amount; y = -dx * amount }
            else -> { x = dx * amount; y = -dy * amount }
        }
    }
}

private class PanelMotionListener(
    private val scene: GlassPanes,
    private val rotation: () -> Int,
    private val strength: () -> Float
) : SensorEventListener, Choreographer.FrameCallback {
    private val frames = Choreographer.getInstance()
    private val matrix = FloatArray(9)
    private val tilt = RelativeTilt()
    private var previous = 0L
    private var scheduled = false
    private var x = 0f
    private var y = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var closed = false

    override fun onSensorChanged(event: SensorEvent) {
        if (closed) return
        val vector = event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            event.sensor.type == Sensor.TYPE_ROTATION_VECTOR
        if (vector) SensorManager.getRotationMatrixFromVector(matrix, event.values)
        tilt.read(if (vector) matrix else event.values, rotation(), vector)
        val scale = strength()
        val tx = tilt.x * scale
        val ty = tilt.y * scale
        // At rest sensor noise is usually much smaller than one visible pixel.
        // Always allow a return to neutral, including after a display rotation.
        if (tx != 0f || ty != 0f) {
            if (max(abs(tx - targetX), abs(ty - targetY)) < .012f) return
        }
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
        scene.move(PanelPose.Flat)
    }
}

@Composable
internal fun PanelParallax(appearance: Appearance) {
    if (!appearance.tiltActive || !ValueAnimator.areAnimatorsEnabled()) return
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scene = LocalGlassPanes.current
    val strength by rememberUpdatedState(appearance.parallax * .01f)
    LaunchedEffect(lifecycle, scene, view) {
        val sensors = view.context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val listener = PanelMotionListener(scene, { view.display?.rotation ?: Surface.ROTATION_0 }, { strength })
            if (!sensors.registerListener(listener, sensor, 16_000)) return@repeatOnLifecycle
            try {
                awaitCancellation()
            } finally {
                sensors.unregisterListener(listener)
                listener.close()
            }
        }
    }
}
