package studio.audio

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Choreographer
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlin.math.*

/** Rotation around the panel centre followed by perspective projection. The glass
 * shader uses the exact inverse in dp to sample the same rounded silhouette. */
internal class PanelPose(x: Float, y: Float) {
    private val yaw = -.118f * x
    private val pitch = .118f * y
    val shiftX = 4f * x
    val shiftY = 3f * y
    private val xx = cos(yaw)
    private val xy = sin(yaw) * sin(pitch)
    private val yy = cos(pitch)
    val px = sin(yaw) / 860f
    val py = -cos(yaw) * sin(pitch) / 860f
    val inverseX = 1f / xx
    val inverseXY = -xy / (xx * yy)
    val inverseY = 1f / yy

    fun fill(matrix: FloatArray, density: Float, width: Float, height: Float) {
        // Limit the displacement on exceptionally tall settings panels.
        val extent = max(1f, max(width, height) / (380f * density))
        val scale = density * extent * extent
        matrix[0] = xx
        matrix[1] = xy
        matrix[2] = 0f
        matrix[3] = 0f
        matrix[4] = yy
        matrix[5] = 0f
        matrix[6] = px / scale
        matrix[7] = py / scale
        matrix[8] = 1f
    }

    companion object {
        val Flat = PanelPose(0f, 0f)
    }
}

@Composable
internal fun Modifier.panelMotion(scene: GlassPanes): Modifier {
    val matrix = remember { Matrix() }
    val values = remember { FloatArray(9) }
    return drawWithContent {
        val pose = scene.pose
        if (pose === PanelPose.Flat) {
            drawContent()
        } else {
            pose.fill(values, density, size.width, size.height)
            matrix.setValues(values)
            val canvas = drawContext.canvas.nativeCanvas
            val saved = canvas.save()
            try {
                canvas.translate(center.x + pose.shiftX * density, center.y + pose.shiftY * density)
                canvas.concat(matrix)
                canvas.translate(-center.x, -center.y)
                drawContent()
            } finally {
                canvas.restoreToCount(saved)
            }
        }
    }.graphicsLayer()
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
        targetX = tilt.x * scale
        targetY = tilt.y * scale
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
