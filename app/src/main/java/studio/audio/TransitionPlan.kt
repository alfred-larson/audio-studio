package studio.audio

internal enum class TrackTransition(private val caption: StudioLabel) {
    NORMAL(StudioLabel("Обычно", "Normal", "Звичайний")), GAPLESS(StudioLabel("Без паузы", "Gapless", "Без пауз")), CROSSFADE(StudioLabel("Кроссфейд", "Crossfade", "Кросфейд"));

    val title: String get() = caption.text

    companion object {
        fun read(raw: String?) = entries.firstOrNull { it.name == raw } ?: NORMAL
    }
}

/** Measure overlap in audible time. Native code uses the remaining render
 * clock to bridge the last partial block or start the fade at an exact frame.
 * Starting the handoff a little earlier leaves room for the Oboe queue. */
internal class TransitionPlan private constructor(
    private val current: EngineConfig,
    val next: EngineConfig,
    val overlap: Int
) {
    companion object {
        private const val LEAD = SAMPLE_RATE * 155 / 1000
        private const val MIN_LENGTH = SAMPLE_RATE
        fun create(
            current: EngineConfig, nextFrames: Long, mode: TrackTransition, seconds: Int,
            nextParams: DoubleArray = current.params
        ): TransitionPlan? {
            if (mode == TrackTransition.NORMAL || current.loop || current.growing || current.start != 0L ||
                current.cutFrames != 0L || current.end < 1 || nextFrames < 1) return null
            // Long tails need their real end, which the input cursor cannot
            // report. The regular playlist path preserves those in full.
            if (mode == TrackTransition.GAPLESS && current.tailFrames > 0) return null
            // The next file cannot borrow a previous song's mapped stems.
            val next = current.copy(start = 0, end = nextFrames, params = nextParams, stems = null)
            val a = current.params.outputFrames(current.end)
            val b = next.params.outputFrames(nextFrames)
            if (minOf(a, b) < MIN_LENGTH) return null
            val overlap = if (mode == TrackTransition.CROSSFADE) {
                minOf(seconds.coerceIn(1, 10) * SAMPLE_RATE.toLong(), a / 2, b / 2).toInt()
            } else 0
            return TransitionPlan(current, next, overlap)
        }
    }

    private val duration = current.params.outputFrames(current.end)

    fun waitMillis(position: Long): Long {
        val left = duration - current.params.outputFrames(position.coerceIn(0L, current.end))
        val remaining = left - overlap - LEAD
        return if (remaining <= 0L) 0L else (remaining * 1000L / SAMPLE_RATE).coerceIn(1L, 500L)
    }
}
