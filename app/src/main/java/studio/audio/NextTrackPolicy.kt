package studio.audio

/** Speculative work must never reach an arbitrary document provider or a
 * remote URL. Pinned recordings are resolved by OfflineAudio, never the vault. */
internal object NextTrackPolicy {
    const val MAX_SECONDS = 12 * 60
    const val MAX_INPUT = 64L * 1024 * 1024
    const val MAX_PCM = MAX_SECONDS * SAMPLE_RATE * 8L
    private const val RESERVE = 512L * 1024 * 1024
    private val mediaRow = Regex("content://media/[A-Za-z0-9_-]+/audio/media/[0-9]+")
    private val mediaDocument = Regex("content://com\\.android\\.providers\\.media\\.documents/document/audio(?:%3[Aa]|:)[0-9]+")
    private val diskDocument = Regex("content://com\\.android\\.externalstorage\\.documents/(?:tree/[^/?#]+/)?document/[^/?#]+")

    fun eligible(track: LibraryTrack, pinned: Boolean): Boolean {
        if (track.shared || track.seconds !in 0..MAX_SECONDS) return false
        if (track.remote) return pinned
        val id = track.uri
        return id.length <= 2048 &&
            (mediaRow.matches(id) || mediaDocument.matches(id) || diskDocument.matches(id))
    }

    fun enoughSpace(size: Long, available: Long) =
        size in 1..MAX_INPUT && available >= size + MAX_PCM + RESERVE

    // Wake at most once in five seconds until the final twelve seconds.
    // Use real listening time even if a speed sweep or a trim is active.
    fun waitMillis(values: DoubleArray, start: Long, position: Long, end: Long): Long {
        if (end <= start) return 0
        val left = values.outputFrames(end - start) - values.outputFrames(position.coerceIn(start, end) - start)
        val beforeWindow = left - 12L * SAMPLE_RATE
        return if (beforeWindow <= 0) 0 else
            (beforeWindow * 1000 / SAMPLE_RATE).coerceIn(1, 5000)
    }
}
