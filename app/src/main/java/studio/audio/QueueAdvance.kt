package studio.audio

/** Only natural playlist advances may skip an unavailable item. Direct picks
 * and manual Next keep their own error. Never cycle through a broken queue. */
internal class QueueAdvance private constructor(
    private val songs: List<LibraryTrack>,
    private val origin: Int,
    val skipped: Int
) {
    companion object {
        const val MAX_ATTEMPTS = 8

        fun start(songs: List<LibraryTrack>, current: String?): QueueAdvance? {
            if (current == null || songs.isEmpty()) return null
            val index = songs.indexOfFirst { it.uri == current }
            return if (index >= 0) QueueAdvance(songs, index, 0) else null
        }
    }

    val track get() = songs[(origin + skipped + 1) % songs.size]

    fun afterFailure(currentQueue: List<LibraryTrack>): QueueAdvance? {
        // The user may have changed the order or removed the unavailable
        // entry while a provider was responding. Don't resurrect an old queue.
        if (currentQueue !== songs && currentQueue != songs) return null
        if (skipped + 1 >= minOf(MAX_ATTEMPTS, songs.size - 1)) return null
        return QueueAdvance(songs, origin, skipped + 1)
    }
}

/** A playback gesture has priority over the intent captured when loading
 * started, including a Pause/Stop or headphone disconnection before attach. */
internal data class PlaybackRequest(val autoStart: Boolean, val sleepGeneration: Long) {
    fun pause() = copy(autoStart = false)
    fun resume(generation: Long) = PlaybackRequest(true, generation)
    fun permitted(generation: Long) = autoStart && sleepGeneration == generation
}
