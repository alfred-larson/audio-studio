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
                if (step % 200 == 0) field.updateDirection(3f, 7f, (step / 200) % 4)
                field.advance(3f / 120f, 360f, 802f, n)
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

    @Test fun whitePixelStarsBreatheWithoutQuantizationOrPositionJumps() {
        val style = ParticleStyle.PIXELS
        val field = ParticlePhysics(style, Random(2))
        check(style.rgb(true) == 0xffffff && style.rgb(false) == 0xffffff)
        val p = field.particles.first()
        p.phase = 0f
        field.advance(0f, 360f, 800f, 1)
        val samples = ArrayList<Float>()
        val horizontal = ArrayList<Float>()
        val vertical = ArrayList<Float>()
        repeat(900) {
            val last = p.radius
            val oldX = p.x
            field.advance(3f / 120f, 360f, 800f, 1)
            check(abs(p.radius - last) < .19f)
            check(abs(p.x - oldX) * 360f < .47f)
            samples.add(p.radius)
            horizontal.add(p.x * 360f)
            vertical.add(p.y * 800f)
        }
        check(horizontal.max() - horizontal.min() in 33f..71f)
        check(vertical.max() - vertical.min() in 3f..9f)
        check(horizontal.zipWithNext().any { (x, y) -> x < y })
        check(horizontal.zipWithNext().any { (x, y) -> x > y })
        check(samples.min() < 1f && samples.max() > 5f && samples.distinct().size > 350)
    }

    @Test fun snowAndBubblesReactInOppositeDirections() {
        for (style in listOf(ParticleStyle.SNOW, ParticleStyle.BUBBLES)) {
            val field = ParticlePhysics(style, Random(86))
            val p = field.particles.first()
            p.x = .5f
            p.y = .5f
            field.advance(.04f, 380f, 720f, 1)
            check((p.y > .5f) == (style == ParticleStyle.SNOW))
            field.updateDirection(9.8f, 0f, Surface.ROTATION_0)
            repeat(40) { field.advance(.016f, 380f, 720f, 1) }
            check((p.x < .5f) == (style == ParticleStyle.SNOW))
        }
    }

    @Test fun relativeTiltStartsAtRestRejectsNoiseAndRecentersOnRotation() {
        val tilt = RelativeTilt()
        fun yaw(angle: Float) = floatArrayOf(cos(angle), 0f, sin(angle), 0f, 1f, 0f, -sin(angle), 0f, cos(angle))
        tilt.read(yaw(.4f), Surface.ROTATION_0, true)
        tilt.read(yaw(.403f), Surface.ROTATION_0, true)
        check(tilt.x == 0f && tilt.y == 0f)
        tilt.read(yaw(1f), Surface.ROTATION_0, true)
        check(abs(tilt.x - 1f) < .001f && tilt.y == 0f)
        tilt.read(yaw(.4f), Surface.ROTATION_90, true)
        check(tilt.x == 0f && tilt.y == 0f)
        tilt.read(yaw(.1f), Surface.ROTATION_90, true)
        check(tilt.y < -.4f && tilt.x == 0f)
        val gravity = RelativeTilt()
        gravity.read(floatArrayOf(0f, 9.8f, 0f), 0, false)
        gravity.read(floatArrayOf(-2f, 7.8f, 4f), 0, false)
        check(gravity.x > 0f && gravity.y < 0f)
    }

    @Test fun glassProjectionFollowsAllFourPanelCornersIncludingTallPanels() {
        val random = Random(880)
        val matrix = FloatArray(9)
        repeat(400) {
            val motion = PanelPose(random.nextFloat() * 2f - 1f, random.nextFloat() * 2f - 1f)
            val density = 1f + random.nextFloat() * 3f
            val halfX = 44f + random.nextFloat() * 326f
            val halfY = 16f + random.nextFloat() * 780f
            motion.fill(matrix, density, 2f * halfX * density, 2f * halfY * density)
            val extent = max(1f, max(halfX, halfY) / 190f)
            for (x in listOf(-halfX, halfX)) for (y in listOf(-halfY, halfY)) {
                val w = 1f + (matrix[6] * x + matrix[7] * y) * density
                val dx = (matrix[0] * x + matrix[1] * y) / w
                val dy = matrix[4] * y / w
                val unrotatedX = dx * motion.inverseX + dy * motion.inverseXY
                val unrotatedY = dy * motion.inverseY
                val f = 1f - (unrotatedX * motion.px + unrotatedY * motion.py) / (extent * extent)
                check(abs(unrotatedX / f - x) < .001f && abs(unrotatedY / f - y) < .001f)
            }
        }
    }
}
