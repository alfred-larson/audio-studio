package studio.audio

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun main() {
    val n = 30L * SAMPLE_RATE
    val p = defaultParams()
    val base = EngineConfig(p, 0, n)
    val cross = TrackTransition.CROSSFADE
    val gap = TrackTransition.GAPLESS
    check(TrackTransition.read(null) == TrackTransition.NORMAL)
    check(TrackTransition.read("unknown") == TrackTransition.NORMAL)
    check(TransitionPlan.create(base, n, TrackTransition.NORMAL, 4) == null)
    for (mode in listOf(cross, gap)) {
        for (invalid in listOf(base.copy(loop = true), base.copy(start = 300), base.copy(growing = true))) {
            check(TransitionPlan.create(invalid, n, mode, 4) == null)
        }
        check(TransitionPlan.create(base, SAMPLE_RATE - 1L, mode, 4) == null)
    }
    val fx = base.copy(params = p.clone().apply { this[Param.REVERB] = 15.0 })
    check(TransitionPlan.create(fx, n, gap, 4) == null)
    check(TransitionPlan.create(fx.copy(keepTail = false), n, gap, 4)?.overlap == 0)
    val plan = requireNotNull(TransitionPlan.create(base, n, cross, 3))
    check(plan.overlap == SAMPLE_RATE * 3 && plan.next == base)
    check(plan.waitMillis(0) == 500L && plan.waitMillis(26L * SAMPLE_RATE) == 500L)
    check(plan.waitMillis((26.75 * SAMPLE_RATE).toLong()) == 95L && plan.waitMillis(n) == 0L)
    check(TransitionPlan.create(base, n, cross, 12)?.overlap == SAMPLE_RATE * 10)
    check(TransitionPlan.create(base, 2L * SAMPLE_RATE, cross, 4)?.overlap == SAMPLE_RATE)
    val fast = base.copy(params = p.clone().apply { this[0] = 2.0 })
    check(TransitionPlan.create(fast, 6L * SAMPLE_RATE, cross, 3)?.overlap == SAMPLE_RATE * 3 / 2)
    val wave = SpeedSweep(.4, 1.7, 3.9, false).samplePath(8)
    val curve = base.copy(params = p.clone().also(wave::writeTo))
    val draw = requireNotNull(TransitionPlan.create(curve, n, cross, 4))
    val end = wave.elapsed(n.toDouble())
    for (k in 1..5900 step 7) {
        val at = wave.sourceAt(end - k * 48.0).toLong()
        val ms = draw.waitMillis(at)
        check(kotlin.math.abs(ms - (k - 4155).coerceIn(0, 500)) <= 1)
    }

    val released = hashSetOf<Long>()
    val chain = PlaybackChain { check(released.add(it)) }
    val a = PlayingFile(File("a"), base, 0)
    val b = PlayingFile(File("b"), base, 0)
    val c = PlayingFile(File("c"), base, 1)
    val first = chain.begin(a)
    a.seek.set(27)
    check(!chain.drained(first, a) && !chain.advance(a, b, 1L))
    a.seek.set(-1)
    check(chain.advance(a, b, 1L))
    a.position = n
    check(chain.current?.position == 0L)
    check(!chain.advance(b, c, 2L) && !chain.drained(first, a))
    check(chain.claim(first, a) == 0L && chain.claim(first + 1, b) == 0L)
    check(chain.claim(first, b) == 1L && chain.claim(first, b) == 0L)
    check(chain.advance(b, c, 2L))
    chain.pause()
    check(released == setOf(2L) && !chain.valid(first))
    val second = chain.begin(a)
    check(chain.advance(a, c, 3L))
    val third = chain.begin(b)
    chain.finish(second)
    check(chain.running && chain.valid(third) && released == setOf(2L, 3L))
    check(chain.drained(third, b) && !chain.advance(b, c, 4L))
    val pool = Executors.newFixedThreadPool(2)
    try {
        for (id in 5L..2504L) {
            val current = chain.begin(a)
            val gate = CountDownLatch(1)
            val commit = pool.submit<Boolean> { gate.await(); chain.advance(a, b, id) }
            val drain = pool.submit<Boolean> { gate.await(); chain.drained(current, a) }
            gate.countDown()
            val started = commit.get(15, TimeUnit.SECONDS)
            check(started != drain.get(15, TimeUnit.SECONDS))
            if (started && id % 2 == 0L) {
                val claim = pool.submit<Long> { chain.claim(current, b) }
                val pause = pool.submit { chain.pause() }
                val handle = claim.get(15, TimeUnit.SECONDS)
                pause.get(15, TimeUnit.SECONDS)
                check((handle == id) != (id in released))
            } else {
                chain.finish(current)
                check(started == (id in released))
            }
        }
    } finally { pool.shutdownNow() }
    println("Queue joins: crop, tails, sweep and overlap clock, permission to switch, seeks, 2500 commit/EOF races and release ownership OK")
}
