package studio.audio

import kotlin.math.floor
import kotlin.math.roundToInt

internal val speedPathSizes = listOf(4, 6, 8, 12, 16)

internal fun validPath(p: DoubleArray): Boolean {
    val n = p[Param.PATH_COUNT]
    if (p[Param.PATH_ENABLED] != 0.0 && p[Param.PATH_ENABLED] != 1.0) return false
    if (n == 0.0 && p[Param.PATH_ENABLED] != 0.0) return false
    if (n != 0.0 && speedPathSizes.none { n == it.toDouble() }) return false
    return (Param.PATH_FIRST until Param.PATH_END).all { p[it] in .25..2.0 }
}

internal fun DoubleArray.savedPath() = List(this[Param.PATH_COUNT].toInt()) { this[Param.PATH_FIRST + it] }

/** A repeated, evenly spaced set of speed points in audible time.
 * Matching slopes at both ends of a segment prevents pitch steps. The
 * harmonic mean limits the slope next to a plateau or a sharp reversal.
 * Keep this integral in sync with SpeedPath.hpp. */
internal class SpeedPath(points: List<Double>, held: Boolean) {
    private val n = points.size
    init {
        require(n in speedPathSizes && points.all { it in .25..2.0 })
    }

    private val segments: Array<Segment>
    private class Segment(
        val offset: Double, val a: Double, val b: Double, val c: Double, val d: Double
    ) {
        fun value(t: Double) = a + t * (b + t * (c + t * d))
        fun area(t: Double) = offset + t * (a + t * (.5 * b + t * (c / 3.0 + t * (.25 * d))))
    }

    init {
        fun slope(i: Int): Double {
            if (held) return 0.0
            val left = points[i] - points[(i + n - 1) % n]
            val right = points[(i + 1) % n] - points[i]
            return if (left * right <= 0.0) 0.0 else 2.0 * left * right / (left + right)
        }
        var offset = 0.0
        segments = Array(n) { i ->
            val j = (i + 1) % n
            val first = points[i]
            val delta = points[j] - first
            val before = slope(i)
            val after = slope(j)
            Segment(offset, first, before, 3.0 * delta - 2.0 * before - after,
                before + after - 2.0 * delta).also { offset = it.area(1.0) }
        }
    }

    fun rate(phase: Double): Double {
        val x = (phase - floor(phase)) * n
        val index = x.toInt().coerceAtMost(n - 1)
        return segments[index].value(x - index).coerceIn(.25, 2.0)
    }

    fun distance(output: Double, period: Double, mean: Double): Double {
        val cycles = floor(output / period)
        val x = ((output - cycles * period) * n / period).coerceIn(0.0, n.toDouble())
        val index = x.toInt().coerceAtMost(n - 1)
        return cycles * (period * mean) + (period / n) * segments[index].area(x - index)
    }
}

/** Sample the old curve when changing its resolution, preserving the first
 * point. The right edge is the same point as the left edge of the next cycle. */
internal fun SpeedSweep.samplePath(count: Int): SpeedSweep {
    require(count in speedPathSizes)
    if (points.size == count) return this
    return copy(points = List(count) { rateAt(it.toDouble() / count).coerceIn(.25, 2.0) })
}

internal fun SpeedSweep.drawPath(
    start: Int, startRate: Double, end: Int, endRate: Double
): SpeedSweep {
    val n = points.size
    require(n > 0 && start in 0..n && end in 0..n && startRate.isFinite() && endRate.isFinite())
    val updated = points.toMutableList()
    // A quick swipe can cross several steps between animation frames.
    for (i in if (start <= end) start..end else start downTo end) {
        val f = if (start == end) 1.0 else (i - start).toDouble() / (end - start)
        val value = startRate * (1.0 - f) + endRate * f
        updated[i % n] = ((value.coerceIn(.25, 2.0) * 100).roundToInt() / 100.0)
    }
    return copy(points = updated)
}
