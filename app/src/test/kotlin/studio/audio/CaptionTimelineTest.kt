package studio.audio

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val labels = parseLyrics("[00:00.500]Вход\n[00:02.500]Шаг <00:03.200>номер <00:03.800>два\n" +
        "[00:04.500]\n[00:05.000]Финиш & пауза\n[00:08.500]За границей")
    val params = defaultParams()
    val start = 48000L
    val end = 288000L
    val real = labels.rendered(start, end, params, 0)
    check(real.size == 3)
    check(real[0] == CaptionSpan(0, 1500, "Вход", emptyList()))
    check(real[1].at == 1500L && real[1].until == 3500L)
    check(real[2] == CaptionSpan(4000, 5000, "Финиш & пауза", emptyList()))
    check(real[1].words.map(WordMark::ms) == listOf(1500L, 2200L, 2800L))
    val lrc = parseLyrics(real.toLrc())
    check(lrc.lines[1].words == real[1].words)
    check(lrc.rendered(0, 5L * SAMPLE_RATE, params, 0) == real)
    val subs = parseLyrics(real.toSrt())
    check(subs.rendered(0, 5L * SAMPLE_RATE, params, 0) == real.map { it.copy(words = emptyList()) })
    params[Param.SPEED] = .5
    val slow = labels.rendered(start, end, params, 200)
    check(slow.first().until == 3400L && slow.last().until == 10000L)
    params[Param.REVERSE] = 1.0
    val rev = labels.rendered(start, end, params, 0)
    check(rev.map { it.text } == real.map { it.text }.reversed())
    check(rev[0].at == 0L && rev[0].until == 2000L && rev[1].at == 3000L)
    check(rev.all { it.words.isEmpty() })
    check(parseLyrics(rev.toLrc()).lines[1] == Cue(2000L, ""))
    check(labels.rendered(start, end, params, 99000).isEmpty())
    check(parseLyrics("Простой текст").rendered(0, end, params, 0).isEmpty())

    val rng = Random(4002)
    params[Param.SWEEP] = 1.0
    repeat(2200) {
        params[Param.REVERSE] = if (rng.nextBoolean()) 1.0 else 0.0
        params[Param.SWEEP_HOLD] = if (rng.nextBoolean()) 1.0 else 0.0
        params[Param.SWEEP_FROM] = rng.nextDouble(.25, 2.0)
        params[Param.SWEEP_TO] = rng.nextDouble(.25, 2.0)
        params[Param.SWEEP_PERIOD] = rng.nextDouble(.50, 15.0)
        val curve = SpeedSweep.active(params)!!
        val list = labels.rendered(start, end, params, 0)
        val forward = params[Param.REVERSE] == 0.0
        val expected = if (forward) real else real.reversed()
        check(list.size == expected.size)
        var at = 0L
        fun verify(ms: Long, target: Long) {
            check(abs(curve.sourceAt(ms * 48.0) / 48.0 - target) < 1.01)
        }
        for ((i, row) in list.withIndex()) {
            check(row.at >= at && row.until > row.at)
            at = row.until
            verify(row.at, if (forward) expected[i].at else 5000 - expected[i].until)
            verify(row.until, if (forward) expected[i].until else 5000 - expected[i].at)
            if (forward) row.words.forEachIndexed { k, word -> verify(word.ms, real[i].words[k].ms) }
        }
    }
    println("Caption export: trimmed, offset, gaps, reverse, SRT/LRC round trips and 2200 speed envelopes OK")
}
