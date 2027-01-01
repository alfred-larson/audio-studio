package studio.audio

import android.view.Surface
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class BackdropTest {
    @Test fun panelBlurUsesBoundedReductionsForEverySliderPosition() {
        for (density in listOf(.75f, 1f, 2.625f, 3f, 4f, 6f)) {
            var previous = 1
            for (percent in 0..100) {
                val px = Appearance(panelBlur = percent).blurDp * density
                val reduction = blurReduction(px)
                check(reduction in previous..32 && reduction.countOneBits() == 1)
                if (percent == 0) check(reduction == 1)
                if (percent == 25 && density >= 2f) check(reduction >= 8)
                previous = reduction
            }
        }
    }

    @Test fun centerCropFillsEachOrientationWithoutDistortion() {
        val crop = FloatArray(2)
        for (src in listOf(.5f, 1f, 16f / 9f, 17f)) for (dst in listOf(.45f, 1f, 2.2f)) {
            backdropCrop(src, dst, crop)
            check(crop.all { it > 0f && it <= 1f } && max(crop[0], crop[1]) == 1f)
            check(abs(src * crop[0] / crop[1] - dst) < .0001f)
        }
    }

    @Test fun allParticleModesKeepBoundedPositionsAtMaximumSpeed() {
        check(ParticleStyle.entries.map { it.code } == (0..5).toList())
        for (style in ParticleStyle.entries) {
            val field = ParticlePhysics(style, Random(58))
            val n = field.count(250)
            check(field.count(10) >= 1 && field.count(100) < n && n <= 95)
            val first = field.particles.first()
            val x = first.x
            val y = first.y
            var lo = 1f
            var hi = 0f
            repeat(1200) { step ->
                val g = ScreenGravity.from(3f, 7f, 6f, (step / 200) % 4)
                field.advance(3f / 120f, 360f, 802f, n, g)
                lo = min(lo, first.alpha)
                hi = max(hi, first.alpha)
                for (i in 0 until n) {
                    val p = field.particles[i]
                    check(p.radius in .01f..18f && p.alpha in 0f..1f)
                    check(p.x in -.06f..1.06f && p.y in -.03f..1.03f)
                }
            }
            check(x != first.x && y != first.y)
            if (style !in listOf(ParticleStyle.SNOW, ParticleStyle.BUBBLES)) check(hi - lo > .12f)
        }
    }

    @Test fun everyParticleModeIsBakedIntoBothLensAndBlur() {
        for (style in ParticleStyle.entries) {
            val a = Appearance(visuals = VisualOptions(enabled = false), particleStyle = style, particles = true)
            check(a.copy(liquidGlass = true).sceneParticles)
            check(a.copy(panelBlur = 25).sceneParticles)
            check(!a.copy(panelBlur = 25, particles = false).sceneParticles)
            check(!a.sceneParticles)
            check(a.copy(visuals = VisualOptions(enabled = true)).sceneParticles)
        }
    }

    @Test fun whitePixelStarsKeepTheirOwnGridAndCrossTheViewport() {
        val style = ParticleStyle.PIXELS
        check(style.rgb(StudioLook.LAVENDER.palette(true)) == 0xffffff &&
            style.rgb(StudioLook.LAVENDER.palette(false)) == 0xffffff)
        val field = ParticlePhysics(style, Random(2))
        val n = field.count(250)
        val radii = field.particles.take(n).map { it.radius }
        check(radii.distinct().size > 8)
        check(radii.max() * 2f <= 10f)
        val frames = mutableSetOf<Int>()
        var crossedX = false
        var crossedY = false
        var left = false
        var right = false
        repeat(4800) {
            val p = field.particles.first()
            val oldX = p.x
            val oldY = p.y
            field.advance(3f / 120f, 360f, 800f, n)
            for (i in 0 until n) check(field.particles[i].radius == radii[i])
            val dx = p.x - oldX
            val dy = p.y - oldY
            if (abs(dx) > .5f) crossedX = true else {
                check(abs(dx) * 360f < 1.65f)
                if (dx < 0f) left = true
                if (dx > 0f) right = true
            }
            if (abs(dy) > .5f) crossedY = true else check(abs(dy) * 800f < .7f)
            frames.add(p.starFrame)
        }
        check(crossedX && crossedY && left && right)
        check(frames == PixelStar.frames.indices.toSet())
        val areas = PixelStar.frames.indices.map { frame ->
            (-4..4).sumOf { y -> max(0, 2 * PixelStar.row(frame, y) - 1) }
        }
        check(areas.first() == 1 && areas.last() < 24)
        check(areas.zipWithNext().all { (a, b) -> b > a })
        // Every mask has the same width and height, and never stretches a cell.
        for (frame in frames) {
            for (y in -4..4) for (x in -4..4) {
                check((abs(x) < PixelStar.row(frame, y)) == (abs(y) < PixelStar.row(frame, x)))
            }
        }
    }

    @Test fun snowCrystalsRetainTheirBranchPatternAndOpacityAsTheyTurn() {
        val field = ParticlePhysics(ParticleStyle.SNOW, Random(45))
        val crystals = field.particles.filter { it.crystal >= 0 }
        check(crystals.map { it.crystal }.toSet() == (0 until SnowCrystals.COUNT).toSet())
        val regular = field.particles.take(field.count(100)).filter { it.crystal >= 0 }
        check(regular.map { it.crystal }.toSet().size == SnowCrystals.COUNT)
        check(SnowPlane.entries.all { plane -> regular.count { it.plane == plane } >= 3 })
        check(crystals.all { it.alpha + .075f <= 1f })
        check(crystals.all { it.radius < 10f })
        val groups = SnowPlane.entries.map { z -> crystals.filter { it.plane == z } }
        check(groups.zipWithNext().all { (further, closer) ->
            further.maxOf { it.radius } < closer.minOf { it.radius }
        })
        for (i in 0..2048) {
            val angle = (2 * PI * i / 2048).toFloat()
            for (p in crystals) {
                val encoded = SnowCrystals.pose(p.crystal, angle, p.alpha)
                val step = encoded.toInt()
                check(step % 8 == p.crystal && step / 8 == i % 2048)
                check(abs((encoded - step) * 2f - p.alpha) < .0011f)
            }
        }
    }

    @Test fun scrollingSnowOutOfViewAndBackPreservesItsPosition() {
        val field = ParticlePhysics(ParticleStyle.SNOW, Random(141))
        val n = field.count(250)
        val start = field.particles.take(n).map { it.x to it.y }
        for (scroll in listOf(0f, -8300f, 5000f, 0f)) {
            field.advance(0f, 320f, 720f, n, scrollDp = scroll, frameSeconds = 2f)
        }
        start.forEachIndexed { index, (x, y) ->
            val p = field.particles[index]
            check(abs(x - p.x) < .00001f && abs(y - p.y) < .00001f)
        }
    }

    @Test fun allThreeSnowPlanesShiftWithTheScreenEvenAtZeroFallSpeed() {
        val field = ParticlePhysics(ParticleStyle.SNOW, Random(158))
        val n = field.count(100)
        val visible = field.particles.take(n)
        check(visible.filter { it.crystal >= 0 }.map { it.plane }.toSet() == SnowPlane.entries.toSet())
        for (p in visible) { p.x = .5f; p.y = .5f }
        val right = ScreenGravity.from(-8f, 6f, 0f, Surface.ROTATION_0)
        fun advance(g: ScreenGravity, y: Float, frames: Int) {
            repeat(frames) { field.advance(0f, 360f, 800f, n, g, y, 1f / frames) }
        }
        advance(ScreenGravity.Upright, -150f, 60)
        advance(right, -250f, 120)
        for (p in visible) {
            check(abs(360f * (p.x - .5f) - p.plane.tilt) < .01f)
            check(abs(800f * (p.y - .5f) + 100f * p.plane.scroll) < .01f)
        }
        advance(ScreenGravity.Upright, -150f, 60)
        check(visible.all { abs(it.x - .5f) < .00001f && abs(it.y - .5f) < .00001f })
    }

    @Test fun snowAndBubblesReactInOppositeDirections() {
        for (style in listOf(ParticleStyle.SNOW, ParticleStyle.BUBBLES)) {
            val field = ParticlePhysics(style, Random(86))
            val p = field.particles.first()
            p.x = .5f
            p.y = .5f
            field.advance(.04f, 380f, 720f, 1)
            check((p.y > .5f) == (style == ParticleStyle.SNOW))
            val g = ScreenGravity.from(9.8f, 0f, 0f, Surface.ROTATION_0)
            repeat(40) { field.advance(.016f, 380f, 720f, 1, g) }
            check((p.x < .5f) == (style == ParticleStyle.SNOW))
        }
    }

    @Test fun panelsFollowTheSnowAcrossAllScreenRotations() {
        for (rotation in listOf(Surface.ROTATION_0, Surface.ROTATION_90,
                Surface.ROTATION_180, Surface.ROTATION_270)) {
            for (sign in listOf(-1f, 1f)) {
                val x = 5f * sign
                val y = 8.44f
                val g = when (rotation) {
                    Surface.ROTATION_90 -> ScreenGravity.from(y, x, 0f, rotation)
                    Surface.ROTATION_180 -> ScreenGravity.from(x, -y, 0f, rotation)
                    Surface.ROTATION_270 -> ScreenGravity.from(-y, -x, 0f, rotation)
                    else -> ScreenGravity.from(-x, y, 0f, rotation)
                }
                check(g.side * sign > .7f && g.pitch == 0f)
                check(g.downX * sign > .5f && g.downY > 0f)
                val s = ParticlePhysics(ParticleStyle.SNOW, Random(45))
                val p = s.particles.first()
                p.x = .5f
                p.y = .5f
                repeat(100) { s.advance(.01f, 360f, 720f, 1, g) }
                check((p.x - .5f) * g.side > 0f)
                val pose = PanelPose(g.side, g.pitch)
                check(pose.rotationX == 0f && pose.shiftX * sign > 0f)
            }
        }
    }

    @Test fun ordinaryPitchDoesNotMoveThePanelsAndDeepPitchOnlyRotatesThem() {
        fun pitch(degrees: Int): ScreenGravity {
            val a = Math.toRadians(degrees.toDouble())
            return ScreenGravity.from(0f, (9.81 * cos(a)).toFloat(), (9.81 * sin(a)).toFloat(), 0)
        }
        for (deg in -65..65) {
            val g = pitch(deg)
            check(g.side == 0f && g.pitch == 0f)
        }
        for (deg in 66..90) {
            val up = pitch(deg)
            val down = pitch(-deg)
            check(up.side == 0f && up.pitch < 0f && up.pitch == -down.pitch)
            val pose = PanelPose(up.side, up.pitch)
            check(pose.shiftX == 0f && pose.rotationY == 0f && abs(pose.rotationX) <= 2.71f)
        }
    }

    @Test fun sensorNoiseAndNearFlatRollNeverSendCardsSideways() {
        val upright = ScreenGravity.from(.4f, 9.8f, 0f, 0)
        check(upright.side == 0f && upright.pitch == 0f)
        for (dx in listOf(-1.4f, -.04f, 0f, .04f, 1.4f)) {
            val flat = ScreenGravity.from(dx, 0f, 9.8f, 0)
            check(flat.side == 0f && flat.downX == 0f && flat.downY > 0f)
        }
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f)) {
            check(ScreenGravity.from(bad, 0f, 0f, 0) === ScreenGravity.Upright)
        }
    }

    @Test fun glassCornersFollowAndroidLayerAtEachDensityAndPanelSize() {
        val random = Random(880)
        repeat(400) {
            val pose = PanelPose(random.nextFloat() * 2f - 1f, random.nextFloat() * 2f - 1f)
            val density = 1f + random.nextFloat() * 3f
            val halfX = 44f + random.nextFloat() * 326f
            val halfY = 16f + random.nextFloat() * 780f
            val distancePx = 72f * PanelPose.camera(density, 2 * halfX * density, 2 * halfY * density)
            val extent = max(1f, max(halfX, halfY) / 190f)
            val rx = Math.toRadians(pose.rotationX.toDouble())
            val ry = Math.toRadians(pose.rotationY.toDouble())
            for (x in listOf(-halfX, halfX)) for (y in listOf(-halfY, halfY)) {
                val w = 1f + (pose.px * x + pose.py * y) / (extent * extent)
                val u = pose.xx * x / w
                val v = (pose.yx * x + pose.yy * y) / w
                val z = sin(rx) * y - cos(rx) * sin(ry) * x
                val perspective = distancePx / (distancePx - z * density)
                check(abs(u - cos(ry) * x * perspective) < .001)
                check(abs(v - (sin(rx) * sin(ry) * x + cos(rx) * y) * perspective) < .001)
            }
        }
    }
}
