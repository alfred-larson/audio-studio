package studio.audio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.random.Random

fun main() {
    val defaults = defaultParams()
    check(SpeedSweep.active(defaults) == null)
    for (count in listOf(78, 82, 87, 105, Param.COUNT)) {
        val p = restoredParams(count) { defaults[it] }
        check(p.contentEquals(defaults))
        for (rate in listOf(.25, .825, 1.0, 1.35, 2.0)) {
            p[Param.SPEED] = rate
            check(p.outputFrames(48912) == ceil(48912 / rate).toLong())
        }
    }
    for (count in listOf(-1, 0, 48, 77, 79, 81, 83, 86, 88, 104, 106, 107, 12344)) {
        check(runCatching { restoredParams(count) { 1.0 } }.isFailure)
    }
    for ((id, invalid) in listOf(
        Param.SWEEP_PERIOD to 0.0, Param.SWEEP_FROM to Double.NaN, Param.SWEEP_TO to 2.1,
        Param.SPEED to 0.0, Param.PITCH to Double.POSITIVE_INFINITY
    )) {
        check(runCatching { restoredParams(Param.COUNT) { if (it == id) invalid else defaults[it] } }.isFailure)
    }
    val rng = Random(42)
    for (i in 0 until 5000) {
        val a = rng.nextDouble(.25, 2.0)
        val b = if (i % 5 == 0) a else rng.nextDouble(.25, 2.0)
        val t = rng.nextDouble(.5, 60.0)
        val s = SpeedSweep(a, b, t, i % 2 == 0)
        val frames = rng.nextLong(1, 7200L * SAMPLE_RATE)
        val target = s.elapsed(frames.toDouble())
        check(abs(s.sourceAt(target) - frames) < 3e-7)
        check(abs(s.rateAt(.5) - b) < 1e-10 && abs(s.rateAt(1.0) - a) < 1e-10)
        check(abs(s.rateAt(0.0) - a) < 1e-10)
        val params = defaults.copyOf().apply {
            this[Param.SWEEP] = 1.0
            this[Param.SWEEP_FROM] = a
            this[Param.SWEEP_TO] = b
            this[Param.SWEEP_PERIOD] = t
            this[Param.SWEEP_HOLD] = if (s.held) 1.0 else 0.0
        }
        check(SpeedSweep.active(params) == s)
        val length = params.outputFrames(frames)
        check(s.sourceAt(length.toDouble()) >= frames - .000001)
        check(s.sourceAt(length - 1.0) < frames + .000001)
        val fit = s.fit(frames)
        if (fit == null) {
            check(frames < SAMPLE_RATE * t * (a + b) / 2)
        } else {
            val (cycles, adjusted) = fit
            check(cycles > 0 && adjusted.seconds in .5..60.0)
            check(abs(adjusted.sourceAt(cycles * adjusted.seconds * SAMPLE_RATE) - frames) < 3e-7)
            check(abs(adjusted.rateAt(adjusted.phaseAt(frames)) - a) < 1e-9)
        }
    }
    val eight = SpeedSweep(.8, 1.2, 8.0, false)
    check(eight.fit(1) == null)
    check(eight.fit(24_000)?.second?.seconds == .5)
    check(eight.fit(SAMPLE_RATE * 32L) == (4 to eight))
    check(presets.keys.intersect(sweepPresets.keys).isEmpty())
    check(presets.values.all { SpeedSweep.active(it) == null })
    val swing = defaultParams()
    sweepPresets.getValue("Качели").writeTo(swing)
    check(SpeedSweep.active(swing) == eight)
    check(swing.outputFrames(SAMPLE_RATE * 16L) == SAMPLE_RATE * 16L)
    println("Sweep timing, 5000 loop fits and render lengths, 78/82/87/105/${Param.COUNT} parameter restore OK")
}
