package studio.audio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive

import kotlin.math.*
import kotlin.random.Random

internal class SnowParticle(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speed: Float,
    val alpha: Float,
    val phase: Float,
    val crystal: Boolean
)

internal class SnowPhysics {
    @Volatile private var targetX = 0f
    @Volatile private var targetY = 1f
    private var directionX = 0f
    private var directionY = 1f
    private var elapsed = 0f

    val particles = Array(95) {
        val depth = Random.nextFloat()

        SnowParticle(
            x = Random.nextFloat(),
            y = Random.nextFloat(),
            radius = 0.65f + depth * 1.35f,
            speed = 21f + depth * 43f,
            alpha = 0.31f + depth * 0.55f,
            phase = Random.nextFloat() * 6.283185f,
            crystal = it % 6 == 0
        )
    }

    fun updateDirection(x: Float, y: Float, rotation: Int) {
        var dx = -x
        var dy = y

        when (rotation) {
            Surface.ROTATION_90 -> {
                dx = y
                dy = x
            }
            Surface.ROTATION_180 -> {
                dx = x
                dy = -y
            }
            Surface.ROTATION_270 -> {
                dx = -y
                dy = -x
            }
        }

        val length = sqrt(dx * dx + dy * dy)

        if (length < 1.5f) {
            targetX = 0f
            targetY = 0.25f
            return
        }

        targetX = dx / length
        targetY = dy / length
    }

    fun count(densityPercent: Int) = (38f * densityPercent / 100f).roundToInt().coerceIn(1, particles.size)

    fun advance(seconds: Float, w: Float, h: Float, count: Int) {
        if (w <= 0f || h <= 0f) return
        elapsed += seconds

        val smoothing = 1f - exp(-seconds / 0.16f)

        directionX += (targetX - directionX) * smoothing
        directionY += (targetY - directionY) * smoothing
        for (index in 0 until count) {
            val p = particles[index]
            val drift = sin(elapsed * .85f + p.phase) * 6.5f
            p.x += (p.speed * directionX + drift * directionY) * seconds / w
            p.y += (p.speed * directionY - drift * directionX) * seconds / h
            if (p.y > 1.035f || p.y < -.035f) {
                p.y = if (p.y > 1f) -.035f else 1.035f
                p.x = Random.nextFloat()
            }
            if (p.x > 1.035f || p.x < -.035f) {
                p.x = if (p.x > 1f) -.035f else 1.035f
                p.y = Random.nextFloat()
            }
        }
    }
}

@Composable
internal fun WinterSnow(
    enabled: Boolean,
    dark: Boolean,
    densityPercent: Int,
    speedPercent: Int,
    fps: Int,
    scene: GlassPanes?,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // One owner for particle motion: either the GL thread or the Compose frame loop.
    val physics = remember(scene) { SnowPhysics() }
    val density = LocalDensity.current.density
    val revision = remember { mutableIntStateOf(0) }
    val speedFactor by rememberUpdatedState(speedPercent / 100f)
    val frameInterval by rememberUpdatedState(1_000_000_000L / fps)
    val count by rememberUpdatedState(physics.count(densityPercent))

    val sensorManager = remember(context) {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }

    val sensor = remember(sensorManager) {
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }

    LaunchedEffect(lifecycle, sensor, physics, density) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    physics.updateDirection(
                        event.values[0],
                        event.values[1],
                        view.display?.rotation ?: Surface.ROTATION_0
                    )
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }

            if (sensor != null) {
                sensorManager.registerListener(listener, sensor, 50_000)
            }

            var previous = 0L
            var next = 0L

            try {
                if (scene != null) {
                    scene.snow = physics
                    awaitCancellation()
                }
                while (isActive) {
                    val time = withFrameNanos { it }

                    if (time + 400_000L < next) continue
                    next = (if (time - next > frameInterval * 2) time else next) + frameInterval

                    val dt = if (previous == 0L) {
                        frameInterval * 1e-9f
                    } else {
                        ((time - previous) / 1_000_000_000f).coerceIn(0.001f, 0.065f)
                    }

                    previous = time
                    physics.advance(dt * speedFactor, view.width / density, view.height / density, count)
                    revision.intValue++
                }
            } finally {
                if (scene != null && scene.snow === physics) scene.snow = null
                sensorManager.unregisterListener(listener)
            }
        }
    }

    if (scene == null) SnowCanvas(physics, count, revision, dark, modifier)
}

@Composable
private fun SnowCanvas(physics: SnowPhysics, count: Int, revision: IntState, dark: Boolean, modifier: Modifier) {
    val color = if (dark) Color.White else Color(0xFF506689)

    val directions = remember {
        Array(6) { index ->
            val angle = Math.PI * index / 3.0
            Offset(cos(angle).toFloat(), sin(angle).toFloat())
        }
    }

    Canvas(modifier = modifier.graphicsLayer()) {
        revision.intValue

        val w = size.width
        val h = size.height

        if (w <= 0f || h <= 0f) return@Canvas

        val densityScale = density
        for (index in 0 until count) {
            val particle = physics.particles[index]
            val center = Offset(particle.x * w, particle.y * h)
            val radius = particle.radius * densityScale
            val paint = color.copy(alpha = particle.alpha)

            if (particle.crystal) {
                for (direction in directions) {
                    drawLine(
                        color = paint,
                        start = center,
                        end = center + direction * (radius * 1.8f),
                        strokeWidth = 0.55f * densityScale,
                        cap = StrokeCap.Round
                    )
                }
            } else {
                drawCircle(color = paint, radius = radius, center = center)
            }
        }
    }
}
