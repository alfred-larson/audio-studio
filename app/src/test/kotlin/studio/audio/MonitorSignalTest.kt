package studio.audio

import kotlin.math.*

// Runs on the host JVM. No Android graphics or audio device needed.
fun main() {
    for (millis in listOf(12, 24, 50, 100)) {
        val scope = MonitorSignal(millis)
        check(scope.frames == millis * 48)
        check(scope.pcm.size <= 5040 * 2)
        for (frame in 0 until scope.pcm.size / 2) {
            val value = sin(2 * PI * 120 * frame / SAMPLE_RATE).toFloat() * .3f
            scope.pcm[2 * frame] = value
            scope.pcm[2 * frame + 1] = -value
        }
        scope.update(1f / 120)
        check(scope.levels[0] == scope.levels[1] && scope.held[0] > .7f)
        for (width in listOf(90f, 401f, 1600f, 2400f)) {
            val n = scope.trace(width, 120f, stereo = true)
            check(n in 4..scope.left.size)
            check(abs(scope.left[n - 2] - width) < .001f)
            for (i in 1 until n step 2) {
                check(scope.left[i] in 0f..120f)
                check(abs(scope.left[i] + scope.right[i] - 120f) < .001f)
            }
            check((1 until n step 2).any { scope.left[it] < 15f })
            check((1 until n step 2).any { scope.left[it] > 105f })
            scope.trace(width, 120f, stereo = false)
            for (i in 1 until n step 2) check(scope.left[i] == 60f)
        }
        scope.pcm.fill(0f)
        repeat(30) { scope.update(1f / 120) }
        check(scope.held[0] > scope.levels[0])
        repeat(210) { scope.update(1f / 120) }
        check(scope.levels[0] == 0f && scope.held[0] == 0f)
        scope.reset()
        check(scope.trace(0f, 120f, true) == 4)
    }
    println("12/24/50/100 ms, stereo, mono, levels and 120 Hz peak hold OK")
}
