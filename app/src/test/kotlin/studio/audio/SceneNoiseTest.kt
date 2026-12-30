package studio.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

fun main() {
    val size = SceneNoise.SIZE
    check((size and (size - 1)) == 0)
    val data = SceneNoise.pixels()
    check(data.isReadOnly && data.isDirect && data.remaining() == size * size * 4)
    check((0 until data.limit()).all { data[it] >= 0f && data[it] < 1f })
    data.position(data.limit())
    check(SceneNoise.pixels().position() == 0)
    fun node(i: Int) = (i + size / 2) and (size - 1)
    fun at(x: Int, y: Int) = data[4 * (node(x) + size * node(y))].toDouble()
    fun smooth(t: Double) = t * t * (3 - 2 * t)
    fun sample(x: Double, y: Double): Double {
        val a = floor(x).toInt()
        val b = floor(y).toInt()
        val u = smooth(x - a)
        val v = smooth(y - b)
        fun row(j: Int) = (1 - u) * at(a, j) + u * at(a + 1, j)
        return (1 - v) * row(b) + v * row(b + 1)
    }
    for (x in -size..size) for (y in -size..size step 7) {
        val i = x.toDouble()
        val j = y.toDouble()
        val e = .00001
        check(abs(sample(i - e, j + .37) - sample(i + e, j + .37)) < 1e-8)
        check(abs(sample(i + .21, j - e) - sample(i + .21, j + e)) < 1e-8)
        check(abs(sample(i + .53, j + .48) - sample(i + size + .53, j - size + .48)) < 1e-11)
    }
    val out = FloatArray(4)
    for (s in listOf(0.0, 905.999, 906.0, 906.001, 2954.0, 3600.0, 86400.0, 8640000.1)) {
        fun drift(value: Double, original: Double) = abs(SceneNoise.wrap(value - original)) < .0002f
        for (shader in listOf("warp", "warp610")) {
            SceneNoise.motion(shader, s, out)
            val t = (s + 118) / 16
            check(abs(out[0]) <= size / 2 && abs(out[1]) <= PI + .00001)
            check(drift(out[0].toDouble(), t))
            check(abs(cos(out[1]) - cos(t)) < 1e-5 && abs(sin(out[1]) - sin(t)) < 1e-5)
        }
        for (shader in listOf("aurora", "aurora610")) {
            SceneNoise.motion(shader, s, out)
            for ((k, speed) in listOf(.1, .06, .4, .2).withIndex()) check(drift(out[k].toDouble(), s * speed))
        }
        SceneNoise.motion("nebula", s, out)
        for (scale in listOf(1.0, 2.1, 4.35)) {
            for ((k, speed) in listOf(.055, -.09).withIndex()) {
                check(abs(SceneNoise.wrap((out[k] - s * speed) * scale)) < .0004f)
            }
        }
    }
    println("Shared noise vertices, continuous boundaries and long-running motion OK")
}
