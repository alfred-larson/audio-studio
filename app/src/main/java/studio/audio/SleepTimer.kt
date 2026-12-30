package studio.audio

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One-shot, scoped to this running playback session. A pending stream is
 * allowed to finish loading after the timer expires, but must not auto-play. */
internal class SleepTimer(
    private val scope: CoroutineScope,
    private val level: (Float) -> Unit,
    private val stopPlayback: () -> Unit,
    private val updateLoop: () -> Unit
) {
    var rule by mutableStateOf<SleepRule?>(null, referentialEqualityPolicy())
        private set
    var stops = 0L
        private set
    private var countdown: Job? = null
    val untilEnd get() = rule == SleepRule.TrackEnd

    fun allowAutoplay(before: Long): Boolean =
        before == stops && rule?.shouldStop(SystemClock.elapsedRealtime(), completed = false) != true

    fun endOfTrack() = replace(SleepRule.TrackEnd)
    fun cancel() = replace(null)

    fun after(minutes: Int, fade: Boolean) {
        val window = SleepRule.after(SystemClock.elapsedRealtime(), minutes, fade)
        replace(window)
        countdown = scope.launch {
            while (rule === window) {
                val now = SystemClock.elapsedRealtime()
                if (window.shouldStop(now, completed = false)) {
                    stops++
                    countdown = null
                    stopPlayback()
                    replace(null)
                    return@launch
                }
                level(window.gain(now))
                delay(window.nextCheck(now))
            }
        }
    }

    /** Consume the one-shot override before considering repeat or playlist advance. */
    fun consumeEnd(): Boolean {
        if (rule?.shouldStop(SystemClock.elapsedRealtime(), completed = true) != true) return false
        stops++
        replace(null)
        return true
    }

    private fun replace(next: SleepRule?) {
        val wasEnd = untilEnd
        countdown?.cancel()
        countdown = null
        rule = next
        level(1f)
        if (wasEnd != untilEnd) updateLoop()
    }
}
