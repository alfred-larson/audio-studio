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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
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

@Composable
internal fun BackgroundParticles(
    enabled: Boolean,
    style: ParticleStyle,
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
    val physics = remember(scene, style) { ParticlePhysics(style) }
    val density = LocalDensity.current.density
    val revision = remember { mutableIntStateOf(0) }
    val speedFactor by rememberUpdatedState(speedPercent / 100f)
    val frameInterval by rememberUpdatedState(1_000_000_000L / fps)
    val count by rememberUpdatedState(physics.count(densityPercent))

    val sensorManager = remember(context) {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }

    val sensor = remember(sensorManager, style) {
        if (!style.followsGravity) null
        else sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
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
                    scene.particles = physics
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
                if (scene != null && scene.particles === physics) scene.particles = null
                sensorManager.unregisterListener(listener)
            }
        }
    }

    if (scene == null) ParticleCanvas(physics, count, revision, dark, modifier)
}

@Composable
private fun ParticleCanvas(physics: ParticlePhysics, count: Int, revision: IntState, dark: Boolean, modifier: Modifier) {
    val color = Color(physics.style.rgb(dark) or 0xff000000.toInt())
    val star = remember {
        Path().apply {
            moveTo(0f, -1f)
            quadraticTo(.04f, -.06f, 1f, 0f)
            quadraticTo(.04f, .06f, 0f, 1f)
            quadraticTo(-.04f, .06f, -1f, 0f)
            quadraticTo(-.04f, -.06f, 0f, -1f)
            close()
        }
    }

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

            when (physics.style) {
                ParticleStyle.SNOW -> if (particle.crystal) {
                    for (direction in directions) {
                        drawLine(paint, center, center + direction * (radius * 1.8f),
                            strokeWidth = .55f * densityScale, cap = StrokeCap.Round)
                    }
                } else drawCircle(paint, radius, center)
                ParticleStyle.STARS -> {
                    drawCircle(paint.copy(alpha = particle.alpha * .09f), radius * .72f, center)
                    withTransform({
                        translate(center.x, center.y)
                        scale(radius, radius, Offset.Zero)
                    }) { drawPath(star, paint) }
                }
                ParticleStyle.PIXELS -> {
                    val cell = max(1f, round(radius / 4.5f))
                    val left = round(center.x - cell * .5f)
                    val top = round(center.y - cell * .5f)
                    for (dy in -4..4) {
                        val span = PixelStar.row(particle.starFrame, dy)
                        if (span == 0) continue
                        drawRect(paint, Offset(left - (span - 1) * cell, top + dy * cell),
                            Size((2 * span - 1) * cell, cell))
                    }
                }
                ParticleStyle.FIREFLIES -> {
                    drawCircle(paint.copy(alpha = particle.alpha * .09f), radius, center)
                    drawCircle(paint.copy(alpha = particle.alpha * .29f), radius * .55f, center)
                    drawCircle(paint, radius * .19f, center)
                }
                ParticleStyle.BUBBLES -> {
                    drawCircle(paint.copy(alpha = particle.alpha * .65f), radius * .87f, center,
                        style = Stroke(width = radius * .11f))
                    drawCircle(paint, radius * .13f, center - Offset(.37f, .44f) * radius)
                }
                ParticleStyle.COMETS -> {
                    val axis = Offset(.6f, .8f) * radius
                    val head = center + axis * .65f
                    drawLine(paint.copy(alpha = particle.alpha * .18f), center - axis * .87f, head,
                        radius * .08f, StrokeCap.Round)
                    drawLine(paint.copy(alpha = particle.alpha * .46f), center - axis * .15f, head,
                        radius * .11f, StrokeCap.Round)
                    drawLine(paint, center + axis * .35f, head, radius * .13f, StrokeCap.Round)
                    drawCircle(paint, radius * .11f, head)
                }
            }
        }
    }
}
