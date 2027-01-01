package studio.audio

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Requests belong to one file. A late position report from the previous
 * track can never overwrite the new track's cursor or consume its seek. */
internal class PlayingFile(
    val pcm: File, val initial: EngineConfig, val from: Long, val overlap: Int = 0
) {
    val config = AtomicReference(initial)
    val seek = AtomicLong(-1L)
    @Volatile var position = from

    // A seek in a newly joined timeline must never be consumed using the
    // previous frame mapping. Only the producer and UI enter these sections.
    @Synchronized fun reposition(frame: Long) {
        position = frame
        seek.set(frame)
    }

    // Translate an outstanding explicit seek, but leave a running producer
    // alone. It uses the hardware cursor at the time it receives the edit.
    @Synchronized fun reselect(next: EngineConfig, frame: Long) {
        position = frame
        if (seek.get() >= 0L) seek.set(frame)
        config.set(next)
    }

    @Synchronized fun takeSeek(applied: EngineConfig): Long =
        if (config.get() === applied) seek.getAndSet(-1L) else -1L

    @Synchronized fun report(applied: EngineConfig, frame: Long) {
        if (config.get() === applied && seek.get() < 0) position = frame
    }
}

/** One producer, one UI controller. The lock is used for ownership changes
 * only, never on the hardware callback and never during a render. */
internal class PlaybackChain(private val retire: (Long) -> Unit) {
    @Volatile var current: PlayingFile? = null
        private set
    @Volatile var running = false
        private set
    @Volatile private var generation = 0L
    private var pending = 0L

    private fun releasePending() {
        val handle = pending
        pending = 0L
        if (handle != 0L) retire(handle)
    }

    @Synchronized fun begin(file: PlayingFile): Long {
        ++generation
        releasePending()
        current = file
        running = true
        return generation
    }

    fun valid(id: Long) = id == generation

    /** On true, the caller has transferred ownership of the prepared DSP.
     * The old file must still be playing with no unconsumed seek. */
    @Synchronized fun advance(previous: PlayingFile, next: PlayingFile, handle: Long): Boolean {
        if (!running || current !== previous || previous.seek.get() >= 0L ||
            pending != 0L || handle == 0L || previous === next) return false
        pending = handle
        current = next
        return true
    }

    @Synchronized fun claim(id: Long, file: PlayingFile): Long {
        if (!valid(id) || file !== current) return 0L
        val handle = pending
        pending = 0L
        return handle
    }

    @Synchronized fun drained(id: Long, file: PlayingFile, applied: EngineConfig = file.config.get()): Boolean {
        if (!valid(id) || file !== current || file.seek.get() >= 0L || file.config.get() !== applied) return false
        running = false
        return true
    }

    @Synchronized fun finish(id: Long) {
        if (!valid(id)) return
        running = false
        releasePending()
    }

    @Synchronized fun pause() {
        ++generation
        running = false
        releasePending()
    }
}
