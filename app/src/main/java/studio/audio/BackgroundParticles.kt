package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.graphicsLayer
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
    palette: Palette,
    densityPercent: Int,
    speedPercent: Int,
    fps: Int,
    scene: GlassPanes?,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    val panes = LocalGlassPanes.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // One owner for particle motion: either the GL thread or the Compose frame loop.
    val physics = remember(scene, style) { ParticlePhysics(style) }
    val density = LocalDensity.current.density
    val revision = remember { mutableIntStateOf(0) }
    val speedFactor by rememberUpdatedState(speedPercent / 100f)
    val frameInterval by rememberUpdatedState(1_000_000_000L / fps)
    val count by rememberUpdatedState(physics.count(densityPercent))

    LaunchedEffect(lifecycle, physics, density, panes) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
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
                    physics.advance(dt * speedFactor, view.width / density, view.height / density, count,
                        panes.gravity, panes.scrollDp, dt)
                    revision.intValue++
                }
            } finally {
                if (scene != null && scene.particles === physics) scene.particles = null
            }
        }
    }

    if (scene == null) ParticleCanvas(physics, count, revision, palette, modifier)
}

@Composable
private fun ParticleCanvas(physics: ParticlePhysics, count: Int, revision: IntState, palette: Palette, modifier: Modifier) {
    val color = Color(physics.style.rgb(palette) or 0xff000000.toInt())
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

    val snow = remember(physics.style) {
        if (physics.style == ParticleStyle.SNOW) SnowCrystals.atlas.asImageBitmap() else null
    }
    val tint = remember(color) { ColorFilter.tint(color) }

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
                ParticleStyle.SNOW -> if (particle.crystal >= 0 && snow != null) {
                    val side = SnowCrystals.TILE
                    val scale = radius / SnowCrystals.RADIUS
                    val tile = IntOffset(particle.crystal % SnowCrystals.COLUMNS * side,
                        particle.crystal / SnowCrystals.COLUMNS * side)
                    withTransform({
                        translate(center.x, center.y)
                        rotate(particle.sway * 180f / PI.toFloat(), Offset.Zero)
                        scale(scale, scale, Offset.Zero)
                    }) {
                        drawImage(snow, srcOffset = tile, srcSize = IntSize(side, side),
                            dstOffset = IntOffset(-side / 2, -side / 2), dstSize = IntSize(side, side),
                            colorFilter = tint, alpha = particle.alpha, filterQuality = FilterQuality.Medium)
                    }
                } else drawCircle(paint, radius * .84f, center)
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
