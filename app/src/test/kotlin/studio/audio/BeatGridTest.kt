package studio.audio

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val seconds = SAMPLE_RATE.toLong()
    val plain = BeatGrid(120.0, 0.0)
    check(plain.period == 24000.0)
    check(plain.slice(0, 4, 2 * seconds) == 0L to 96000L)
    check(plain.slice(0, 4, 2 * seconds - 1) == null)
    check(plain.slice(2 * seconds - 1, 2, 2 * seconds) == 48000L to 96000L)
    check(plain.rescale(2.0)?.bpm == 240.0)
    check(plain.rescale(.5)?.bpm == 60.0)
    check(plain.rescale(3.0) == null && plain.rescale(.1) == null)
    val offset = BeatGrid(120.0, 1000.0)
    check(offset.nearest(510, 100000L) == 1000L)
    check(offset.nearest(450, 100000L) == 0L)
    check(offset.nearest(99999, 100000L) == 100000L)
    check(offset.slice(0L, 1, 100000L) == 1000L to 25000L)
    check(offset.slice(24990L, 2, 100000L) == 25000L to 73000L)
    check(offset.fit(SpeedSweep(.7, 1.3, 10.0, true), 4)?.seconds == 2.0)
    check(offset.fit(SpeedSweep(.5, 1.5, 10.0, false), 0) == null)
    for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, .0, -42.0, 29.99, 321.0))
        check(runCatching { BeatGrid(bad) }.isFailure)
    val random = Random(93490)
    repeat(15000) {
        val grid = BeatGrid(random.nextDouble(30.0, 320.0), random.nextDouble(0.0, 1000000.0))
        val total = random.nextLong(1, 60L * 60 * 6 * SAMPLE_RATE)
        val cursor = random.nextLong(total)
        val beats = 1 shl random.nextInt(8)
        val snapped = grid.nearest(cursor, total)
        check(snapped in 0..total && abs(snapped - cursor) < grid.period * .5 + 1)
        grid.slice(cursor, beats, total)?.let { (a, b) ->
            check(a >= 0L && a < b && b <= total)
            check(abs(b - a - grid.period * beats) < 1.0001)
            check(a == grid.nearest(a, total) && b == grid.nearest(b, total))
        }
        val sweep = SpeedSweep(random.nextDouble(.25, 2.0), random.nextDouble(.25, 2.0), 2.0, random.nextBoolean())
        grid.fit(sweep, beats)?.let {
            check(abs(it.sourceAt(it.seconds * SAMPLE_RATE) - grid.period * beats) < 1e-5)
        }
    }

    val tap = TapTempo()
    check(tap.tap(0, null, 0) == null)
    check(tap.tap(40_000_000L, null, 0) == null && tap.taps == 1)
    check(tap.tap(500_000_000L, null, 0) == null)
    check(tap.tap(1_000_000_000L, null, 0)?.bpm == 120.0)
    check(tap.tap(11_000_000_000L, null, 0) == null)
    tap.clear()
    check(tap.taps == 0)
    var time = 0L
    var tempo: BeatGrid? = null
    for (i in 0..16) {
        time += random.nextLong(300_000_000L, 1_000_000_000L)
        tempo = tap.tap(time, i * 24000L, i * 24000L)
    }
    check(tempo?.bpm == 120.0 && tempo.phase == 0.0 && tap.taps == 9)
    check(tap.tap(time + 500_000_000L, 99L, 99L) == null && tap.taps == 1)
    println("Beat grid OK: 15000 cuts and sweep fits, half and double time, taps at changing rates, seek and reset")
}
