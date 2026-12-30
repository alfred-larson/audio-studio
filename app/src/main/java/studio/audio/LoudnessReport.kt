package studio.audio

import kotlin.math.*

/** Stereo measurement of the rendered selection, before encoding. Null = no usable signal. */
internal data class LoudnessReport(
    val frames: Long,
    val integrated: Double?,
    val samplePeak: Double?,
    val truePeak: Double?,
    val rmsLeft: Double?,
    val rmsRight: Double?,
    val correlation: Double?,
    val momentaryMax: Double?,
    val shortMax: Double?,
    val overFrames: Long,
    val peakAt: Long,
    val trend: List<Double?>
) {
    companion object {
        // See Loudness::report in Loudness.hpp. Keep quiet bins as gaps, not zeros (0 LUFS).
        fun read(data: DoubleArray): LoudnessReport {
            require(data.size in 11..191)
            fun whole(i: Int, limit: Long): Long {
                val n = data[i].toLong()
                require(n in 0..limit && data[i] == n.toDouble())
                return n
            }
            fun level(i: Int): Double? {
                val value = data[i]
                require(value == Double.NEGATIVE_INFINITY || value.isFinite())
                return value.takeIf { it.isFinite() }
            }
            val frames = whole(0, 1L shl 52)
            require(frames > 0)
            val phase = data[6].takeUnless { it.isNaN() }
            require(phase == null || phase in -1.0..1.0)
            val peak = level(2)
            val intersample = level(3)
            require(peak == null && intersample == null ||
                peak != null && intersample != null && intersample >= peak)
            return LoudnessReport(
                frames, level(1), peak, intersample, level(4), level(5), phase,
                level(7), level(8), whole(9, frames), whole(10, frames - 1),
                (11 until data.size).map(::level)
            )
        }
    }

    /** Output time mapped to the transport timeline. Reverse changes the reader, not the clock. */
    fun peakPosition(params: DoubleArray, start: Long, end: Long): Long? {
        if (samplePeak == null || end <= start || peakAt >= params.outputFrames(end - start)) return null
        val frame = SpeedSweep.active(params)?.sourceAt(peakAt.toDouble()) ?: (peakAt * params[Param.SPEED])
        return start + frame.roundToLong().coerceIn(0, end - start - 1)
    }

    /** The master gain follows the effects. A downstream limiter would invalidate a linear estimate. */
    fun suggest(params: DoubleArray, target: Int, bypass: Boolean): GainProposal? {
        if (bypass || params[Param.LIMITER] != 0.0 || target !in -36..-6) return null
        val current = params[Param.VOLUME]
        if (current !in .01..300.0 || integrated == null || truePeak == null) return null
        val desired = target - integrated
        val headroom = -1.0 - truePeak
        val limit = 20 * log10(300.0 / current)
        val delta = minOf(desired, headroom, limit)
        val next = floor(current * 10.0.pow(delta / 20) * 100.0 + 1e-8).coerceAtMost(30000.0) / 100.0
        if (next !in .01..300.0) return null
        val gain = 20 * log10(next / current)
        if (truePeak + gain > -1.0 + 1e-7) return null
        val bound = when {
            delta == desired -> GainBound.TARGET
            delta == headroom -> GainBound.PEAK
            else -> GainBound.VOLUME
        }
        return GainProposal(next, integrated + gain, truePeak + gain, bound)
    }
}

internal enum class GainBound { TARGET, PEAK, VOLUME }
internal data class GainProposal(
    val volume: Double, val predictedLufs: Double, val predictedPeak: Double, val bound: GainBound
)
