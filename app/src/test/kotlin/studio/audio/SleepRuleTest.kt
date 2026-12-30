package studio.audio

fun main() {
    check(timerText(0) == "00:00")
    check(timerText(-1) == "00:00")
    check(timerText(1) == "00:01")
    check(timerText(59_001) == "01:00")
    check(timerText(900_000) == "15:00")
    check(timerText(7_200_000) == "2:00:00")
    check(!SleepRule.TrackEnd.shouldStop(Long.MAX_VALUE, false))
    check(SleepRule.TrackEnd.shouldStop(0L, true))
    check(runCatching { SleepRule.after(0L, 0, true) }.isFailure)
    check(runCatching { SleepRule.after(0L, 121, false) }.isFailure)
    check(runCatching { SleepRule.after(Long.MAX_VALUE, 15, false) }.isFailure)

    val origin = 124_776_281_927L
    for (minutes in 1..120) for (fade in listOf(true, false)) {
        val window = SleepRule.after(origin, minutes, fade)
        val duration = 60_000L * minutes
        check(window.nextCheck(origin) == duration - if (fade) SleepRule.FADE_MS else 0L)
        var now = origin
        var gain = 1f
        var ticks = 0
        while (now < window.at) {
            check(!window.shouldStop(now, false) && !window.shouldStop(now, true))
            check(window.gain(now) in 0f..gain)
            if (now <= window.at - 8000 || !fade) check(window.gain(now) == 1f)
            if (fade && now == window.at - 4000) check(window.gain(now) == .25f)
            gain = window.gain(now)
            val wait = window.nextCheck(now)
            check(wait > 0L)
            now += wait
            ticks++
            check(ticks <= 161)
        }
        check(now == window.at && ticks == if (fade) 161 else 1)
        check(window.gain(now) == 0f && window.nextCheck(now) == 0L)
        check(window.shouldStop(now, false) && window.shouldStop(now, true))
        check(window.shouldStop(now + 600_000, false))
    }
    println("Sleep timer: 240 windows, track end, monotone 8s fade, no periodic wakeups before fade OK")
}
