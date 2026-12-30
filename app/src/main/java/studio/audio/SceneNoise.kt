package studio.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * One fixed set of corner values per process. Neighbouring GPU fragments used
 * to recompute each shared corner with different floating point expressions.
 * A tiny difference in fract(hash) can displace an entire column of highlights.
 * Channels follow the original Paper Warp and Shabon FX noise functions.
 */
internal object SceneNoise {
    const val SIZE = 128
    private fun fract(v: Float) = v - floor(v)
    private fun seed(a: Float) = fract(sin(a) * 43758.5453f)

    private val samples: FloatBuffer by lazy {
        val data = ByteBuffer.allocateDirect(SIZE * SIZE * 4 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (iy in -SIZE / 2 until SIZE / 2) {
            for (ix in -SIZE / 2 until SIZE / 2) {
                val x = ix.toFloat()
                val y = iy.toFloat()
                val a = fract(x * .3183099f) + .1f
                val b = fract(y * .3678794f) + .1f
                val d = a * (a + 19.19f) + b * (b + 19.19f)
                data.put(fract((a + d) * (b + d)))
                data.put(seed(x + y * 57f))
                data.put(seed(x * 127.1f + y * 311.7f))
                data.put(seed(x * 269.5f + y * 183.3f))
            }
        }
        data.rewind()
        data
    }

    fun pixels(): FloatBuffer = samples.asReadOnlyBuffer()

    // Reduce time on the CPU before converting to float. Spatial offsets and
    // rotations have different periods and must never wrap as a single clock.
    fun wrap(t: Double, period: Double = SIZE.toDouble()): Float =
        (t - period * floor(t / period + .5)).toFloat()

    fun motion(shader: String, seconds: Double, out: FloatArray) {
        when (shader) {
            "warp", "warp610" -> {
                val t = (seconds + 118.0) / 16.0
                out[0] = wrap(t)
                out[1] = wrap(t, 2.0 * PI)
            }
            "aurora", "aurora610" -> {
                val t = seconds * .2
                out[0] = wrap(t * .5)
                out[1] = wrap(t * .3)
                out[2] = wrap(t * 2.0)
                out[3] = wrap(t)
            }
            "nebula" -> {
                // All dust octaves (1, 2.1, 4.35) repeat after 20 table widths.
                out[0] = wrap(seconds * .055, SIZE * 20.0)
                out[1] = wrap(seconds * -.09, SIZE * 20.0)
            }
        }
    }
}
