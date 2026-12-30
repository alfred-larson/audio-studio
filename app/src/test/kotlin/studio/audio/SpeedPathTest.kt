package studio.audio

import kotlin.math.*
import kotlin.random.Random

fun main() {
    val simple = SpeedSweep(.68, 1.31, 5.3, false)
    val base = simple.samplePath(8)
    check(base.points.size == 8 && base.drawn)
    check(abs(base.points[0] - simple.from) < 1e-8 && abs(base.points[4] - simple.to) < 1e-8)
    val drawn = base.drawPath(1, .52, 5, 1.48)
    check(drawn.points.subList(1, 6) == listOf(.52, .76, 1.0, 1.24, 1.48))
    check(base.drawPath(5, 1.48, 1, .52) == drawn)
    check(drawn.drawPath(8, 1.65, 8, 1.73).points.first() == 1.73)
    check(drawn.drawPath(3, 0.0, 4, 3.0).points.subList(3, 5) == listOf(.25, 2.0))
    check(drawn.samplePath(16).points.filterIndexed { i, _ -> i % 2 == 0 } == drawn.points)
    check(runCatching { simple.samplePath(5) }.isFailure)
    check(runCatching { drawn.copy(points = listOf(.25, 1.0, 1.0, Double.NaN)) }.isFailure)
    val p = defaultParams()
    drawn.writeTo(p)
    check(SpeedSweep.active(p) == drawn)
    check(SoundPreset.validParams(p))
    val encoded = SoundPreset("Рисунок", p).export()
    check(SpeedSweep.active(SoundPreset.fromFile(encoded).values) == drawn)
    val old = restoredParams(87) { p[it] }
    check(SpeedSweep.active(old) == simple)
    simple.writeTo(p)
    check(SpeedSweep.active(p) == simple && p.savedPath() == drawn.points)
    p[Param.PATH_ENABLED] = 1.0
    check(SpeedSweep.active(p) == drawn)
    val bad = listOf(Param.PATH_ENABLED to -1.0, Param.PATH_COUNT to 7.0,
        Param.PATH_COUNT to 8.5, Param.PATH_COUNT to 0.0, Param.PATH_FIRST to .24,
        Param.PATH_FIRST + 15 to 2.5, Param.PATH_FIRST + 1 to Double.NaN)
    for ((id, invalid) in bad) {
        val altered = p.copyOf().apply { this[id] = invalid }
        check(!SoundPreset.validParams(altered))
        check(runCatching { restoredParams(altered.size) { altered[it] } }.isFailure)
    }
    val lines = parseLyrics("[00:00.500]Линия\n[00:02.500]Два\n[00:04.500]")
    val labels = lines.rendered(0L, 6L * SAMPLE_RATE, p, 0)
    check(labels.size == 2 && labels[0].at == (drawn.elapsed(.5 * SAMPLE_RATE) / 48).roundToLong())
    check(labels[0].until == (drawn.elapsed(2.5 * SAMPLE_RATE) / 48).roundToLong())

    val rng = Random(48912)
    var cases = 0
    for (n in speedPathSizes) for (held in listOf(false, true)) repeat(350) { z ->
        val data = List(n) { i ->
            when (z % 7) {
                0 -> 1.25
                1 -> if (i % 3 == 0) 2.0 else .25
                else -> rng.nextDouble(.25, 2.0)
            }
        }
        val s = SpeedSweep(1.0, 1.0, if (z % 4 == 0) .5 else rng.nextDouble(.5, 60.0), held, data)
        check(s.rateAt(1.0) == s.rateAt(0.0) && s.rateAt(-1.0) == data.first())
        for (i in data.indices) {
            val a = data[i]
            val b = data[(i + 1) % n]
            check(abs(s.rateAt(i.toDouble() / n) - a) < 1e-10)
            repeat(12) {
                val v = s.rateAt((i + rng.nextDouble()) / n)
                check(v >= min(a, b) - 1e-11 && v <= max(a, b) + 1e-11)
            }
        }
        val source = rng.nextLong(1, 7200L * SAMPLE_RATE)
        val t = s.elapsed(source.toDouble())
        check(abs(s.sourceAt(t) - source) < 1e-6)
        check(abs(s.sourceAt(t + .5) - s.sourceAt(t - .5) - s.rateAt(s.phaseAt(source))) < 1.65e-6)
        s.writeTo(p)
        check(SpeedSweep.active(p) == s)
        val length = p.outputFrames(source)
        check(s.sourceAt(length.toDouble()) >= source - .000001)
        check(s.sourceAt(length - 1.0) < source + .000001)
        val fit = s.fit(source)
        if (fit != null) {
            val (cycles, adjusted) = fit
            check(cycles > 0 && adjusted.points == data)
            check(abs(adjusted.sourceAt(cycles * adjusted.seconds * SAMPLE_RATE) - source) < 1e-6)
            check(abs(adjusted.rateAt(adjusted.phaseAt(source)) - data.first()) < 2e-8)
        }
        val grid = BeatGrid(137.0)
        val synced = requireNotNull(grid.fit(s, 8))
        check(synced.points == data)
        check(abs(synced.sourceAt(synced.seconds * SAMPLE_RATE) - 8 * grid.period) < 1e-6)
        ++cases
    }
    println("Speed path: $cases drawings, sampling, drag, loop seam, labels, BPM, range, presets, legacy restore OK")
}
