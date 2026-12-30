package studio.audio

/** The deadline is in elapsed realtime, independent of tempo or wall clock changes. */
internal sealed class SleepRule {
    data object TrackEnd : SleepRule()
    data class Deadline(val at: Long, val fade: Boolean) : SleepRule() {
        init { require(at >= 0L) }
        fun remaining(now: Long) = (at - now).coerceAtLeast(0L)

        fun gain(now: Long): Float {
            val left = remaining(now)
            if (left == 0L) return 0f
            if (!fade || left >= FADE_MS) return 1f
            val relative = left.toFloat() / FADE_MS
            return relative * relative
        }

        // No periodic timer wakes until the fade begins.
        fun nextCheck(now: Long): Long {
            val left = remaining(now)
            return when {
                !fade -> left
                left > FADE_MS -> left - FADE_MS
                else -> minOf(50L, left)
            }
        }
    }

    fun shouldStop(now: Long, completed: Boolean): Boolean = when (this) {
        TrackEnd -> completed
        is Deadline -> remaining(now) == 0L
    }

    companion object {
        const val FADE_MS = 8_000L
        fun after(now: Long, minutes: Int, fade: Boolean): Deadline {
            require(now >= 0 && minutes in 1..120)
            return Deadline(Math.addExact(now, minutes * 60_000L), fade)
        }
    }
}

internal fun timerText(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0L) + 999L) / 1000L
    return (if (seconds < 3600L) "" else "${seconds / 3600}:") +
        (seconds / 60 % 60).toString().padStart(2, '0') + ":" + (seconds % 60).toString().padStart(2, '0')
}
