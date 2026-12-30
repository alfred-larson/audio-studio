package studio.audio

import kotlin.math.*
import kotlin.random.Random

fun main() {
    val input = doubleArrayOf(2_160_000.0, -15.844, -11.503, -11.490, -18.1, -18.0, .04,
        -11.3, -13.6, 0.0, 9600.0, -20.0, Double.NEGATIVE_INFINITY, -14.4)
    val report = LoudnessReport.read(input)
    val p = defaultParams()
    val suggested = checkNotNull(report.suggest(p, -14, false))
    check(suggested.bound == GainBound.TARGET && suggested.volume in 123.6..123.7)
    check(abs(suggested.predictedLufs + 14) < .001)
    check(report.integrated == -15.844 && report.trend == listOf(-20.0, null, -14.4))
    check(report.peakPosition(p, 1200, 2161200) == 10800L)
    check(report.peakPosition(p, 1200, 10800) == null)
    p[Param.SPEED] = .25
    check(report.peakPosition(p, 1200, 10800) == 3600L)
    p[Param.REVERSE] = 1.0
    check(report.peakPosition(p, 1200, 10800) == 3600L)
    p[Param.SWEEP] = 1.0
    check(report.peakPosition(p, 1200, 2161200) ==
        1200 + checkNotNull(SpeedSweep.active(p)).sourceAt(9600.0).roundToLong())

    val quiet = Double.NEGATIVE_INFINITY
    val silence = LoudnessReport.read(doubleArrayOf(1.0, quiet, quiet, quiet, quiet, quiet,
        Double.NaN, quiet, quiet, 0.0, 0.0))
    check(silence.integrated == null && silence.truePeak == null && silence.correlation == null)
    check(silence.peakPosition(p, 0, 1) == null && silence.suggest(p, -14, false) == null)
    check(report.suggest(p, -14, true) == null)
    p[Param.LIMITER] = 1.0
    check(report.suggest(p, -14, false) == null)
    p[Param.LIMITER] = 0.0
    p[Param.VOLUME] = 0.0
    check(report.suggest(p, -14, false) == null)
    p[Param.VOLUME] = 100.0
    val hot = report.copy(samplePeak = 1.5, truePeak = 2.0)
    val safe = checkNotNull(hot.suggest(p, -14, false))
    check(safe.bound == GainBound.PEAK && safe.volume == 70.79 && safe.predictedPeak <= -1.0)
    val boosted = report.copy(integrated = -49.0, truePeak = -22.0).suggest(p, -16, false)
    check(boosted?.bound == GainBound.VOLUME && boosted.volume == 300.0)
    check(report.suggest(p, -2, false) == null)
    for ((index, invalid) in listOf(
        0 to 0.0, 0 to 9.5, 1 to Double.NaN, 2 to Double.POSITIVE_INFINITY,
        3 to -12.0, 6 to -1.1, 9 to -1.0, 10 to input[0], 11 to Double.NaN
    )) {
        val bad = input.copyOf().apply { this[index] = invalid }
        check(runCatching { LoudnessReport.read(bad) }.isFailure)
    }
    check(runCatching { LoudnessReport.read(input.copyOf(10)) }.isFailure)
    check(runCatching { LoudnessReport.read(input.copyOf(192)) }.isFailure)
    val rng = Random(31)
    var tested = 0
    repeat(40_000) {
        p[Param.VOLUME] = rng.nextInt(1, 30001) / 100.0
        val peak = rng.nextDouble(-65.0, 20.0)
        val level = rng.nextDouble(-69.9, peak)
        val r = report.copy(integrated = level, truePeak = peak)
        val target = rng.nextInt(-36, -5)
        val gain = r.suggest(p, target, false) ?: return@repeat
        check(gain.predictedPeak <= -1.0 + 1e-7 && gain.predictedLufs <= target + 1e-7)
        check(gain.volume in .01..300.0)
        if (gain.volume < 300.0) {
            val louder = 20 * log10((gain.volume + .01) / p[Param.VOLUME])
            check(level + louder > target - 1e-7 || peak + louder > -1.0 - 1e-7)
        }
        tested++
    }
    check(tested > 39_800)
    println("Meter report, silence, invalid data, playback mapping, gain and peak headroom on $tested mixes OK")
}
