package studio.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Test

class LiquidMotionTest {
    private val silence = FloatArray(7)
    private val bass = floatArrayOf(1f, 0f, 0f, .4f, 0f, 0f, 1f)
    private val highs = floatArrayOf(0f, .7f, 1f, .4f, 0f, 0f, 0f)

    @Test fun noDisplacementInSilenceOrFromPanAlone() {
        val motion = LiquidMotion()
        val pan = silence.copyOf().apply { this[4] = -2f; this[5] = 2f }
        repeat(180) { motion.advance(1f / 60, 1f, pan) }
        check(motion.values.all { it == 0f })
    }

    @Test fun beatCarriesForwardInsteadOfSpringingBack() {
        val motion = LiquidMotion()
        repeat(10) { motion.advance(1f / 120, 1f, bass) }
        val peak = motion.values[2]
        check(peak in .04f.. .35f)
        repeat(720) {
            val before = motion.values[0]
            motion.advance(1f / 120, 1f, silence)
            check(motion.values[0] >= before)
        }
        check(motion.values[0] > .15f && motion.values[2] < .00001f && motion.values[3] < .00001f)
    }

    @Test fun bandsMoveDifferentPartsOfTheSurfaceAtAnyRefreshRate() {
        fun play(rate: Int, input: FloatArray): FloatArray {
            val motion = LiquidMotion()
            repeat(4 * rate) { motion.advance(1f / rate, 1f, input) }
            return motion.values
        }
        val reference = play(120, bass)
        val light = play(120, highs)
        check(reference[2] > 5 * reference[3] && light[3] > 5 * light[2])
        for (fps in listOf(30, 60, 90, 144)) {
            val other = play(fps, bass)
            check(reference.indices.all { abs(reference[it] - other[it]) < .04f })
        }
    }

    @Test fun maximumResponseWrapsWithNoDiscontinuityOrNewFrameBuffers() {
        val motion = LiquidMotion()
        val values = motion.values
        val loud = FloatArray(7) { 2f }
        repeat(120 * 600) {
            val before = sin(values[0])
            motion.advance(1f / 120, 2f, loud)
            check(motion.values === values && abs(sin(values[0]) - before) < .09f)
            check(values[0] in 0f..(2 * PI).toFloat() && values[1] in 0f..(2 * PI).toFloat())
            check(values[2] in 0f..2f && values[3] in 0f..2f)
        }
    }
}
