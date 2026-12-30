package studio.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.roundToInt

/**
 * One period is A → B → A in playback seconds. As in SpeedSweep.hpp, the
 * integral is monotone, so a seek needs no history and a crop starts at A.
 * All frame offsets here are relative to the beginning of the selection.
 */
internal data class SpeedSweep(
    val from: Double, val to: Double, val seconds: Double, val held: Boolean,
    val points: List<Double> = emptyList()
) {
    private val path = if (points.isEmpty()) null else SpeedPath(points, held)
    val drawn get() = path != null
    // Adjacent Hermite slopes cancel across one complete cycle.
    val mean = if (drawn) points.average() else (from + to) / 2.0
    private val span = (from - to) / 2.0
    private val hold = if (held) .5 else 0.0
    private val period = seconds * SAMPLE_RATE
    private val distance = period * mean

    init {
        require(from in .25..2.0 && to in .25..2.0 && seconds in .5..60.0)
    }

    fun rateAt(phase: Double): Double {
        path?.let { return it.rate(phase) }
        val angle = 2 * PI * phase
        val s = sin(angle)
        return mean + span * cos(angle) * (1.0 + hold * s * s)
    }

    fun sourceAt(outputFrames: Double): Double {
        path?.let { return it.distance(outputFrames, period, mean) }
        val s = sin(2 * PI * (outputFrames / period))
        return mean * outputFrames + span * (period / (2 * PI)) * s * (1.0 + hold / 3.0 * s * s)
    }

    fun elapsed(sourceFrames: Double): Double {
        if (sourceFrames <= 0.0) return 0.0
        if (!drawn && span == 0.0) return sourceFrames / mean
        val turns = floor(sourceFrames / distance)
        val target = sourceFrames - turns * distance
        if (target <= 0.0) return turns * period
        var low = 0.0
        var high = period
        repeat(50) {
            val mid = .5 * (low + high)
            if (sourceAt(mid) < target) low = mid else high = mid
        }
        return turns * period + .5 * (low + high)
    }

    fun phaseAt(sourceFrame: Long): Double {
        val turns = elapsed(sourceFrame.toDouble()) / period
        return turns - floor(turns)
    }

    // A whole number of periods gives the same rate on each side of the loop seam.
    // Keep the exact, unrounded period. The text field rounds for display only.
    fun fit(sourceFrames: Long): Pair<Int, SpeedSweep>? {
        val duration = sourceFrames / (mean * SAMPLE_RATE)
        if (duration < .5) return null
        val minimum = ceil(duration / 60.0).toInt().coerceAtLeast(1)
        val maximum = floor(duration / .5).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
        val cycles = (duration / seconds).roundToInt().coerceIn(minimum, maximum)
        return cycles to copy(seconds = (duration / cycles).coerceIn(.5, 60.0))
    }

    fun writeTo(p: DoubleArray) {
        p[Param.SWEEP] = 1.0
        p[Param.SWEEP_FROM] = from
        p[Param.SWEEP_TO] = to
        p[Param.SWEEP_PERIOD] = seconds
        p[Param.SWEEP_HOLD] = if (held) 1.0 else 0.0
        p[Param.PATH_ENABLED] = if (drawn) 1.0 else 0.0
        // Park the last drawing while the two-point sweep is selected.
        if (drawn) {
            p[Param.PATH_COUNT] = points.size.toDouble()
            for (i in 0 until Param.PATH_MAX) p[Param.PATH_FIRST + i] = points.getOrNull(i) ?: 1.0
        }
    }

    companion object {
        fun active(p: DoubleArray): SpeedSweep? {
            if (p[Param.SWEEP] <= .5) return null
            return SpeedSweep(p[Param.SWEEP_FROM], p[Param.SWEEP_TO], p[Param.SWEEP_PERIOD],
                p[Param.SWEEP_HOLD] > .5, if (p[Param.PATH_ENABLED] > .5) p.savedPath() else emptyList())
        }
    }
}

internal val sweepPresets get() = linkedMapOf(
    localText("Качели", "Swing", "Гойдалка") to SpeedSweep(.8, 1.2, 8.0, false),
    localText("Кассета", "Cassette", "Касета") to SpeedSweep(.976, 1.024, 1.5, false),
    localText("Прилив", "Tide", "Приплив") to SpeedSweep(.68, 1.06, 16.0, true),
    localText("Пульс", "Pulse", "Пульс") to SpeedSweep(1.3, .7, 2.0, true)
)

internal fun DoubleArray.outputFrames(sourceFrames: Long): Long {
    if (sourceFrames <= 0) return 0
    val curve = SpeedSweep.active(this)
    return if (curve != null) ceil(curve.elapsed(sourceFrames.toDouble()) - 1e-7).toLong()
    else ceil(sourceFrames / this[Param.SPEED]).toLong()
}
