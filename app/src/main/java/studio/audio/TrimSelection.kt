package studio.audio

/**
 * Handles and markers use original PCM frames [a, b). The engine, transport
 * and render clock see a continuous [start, end) with the hole closed.
 * A zero-width hole is a deliberate, reversible no-op.
 */
internal data class TrimSelection(
    val frames: Long,
    val a: Long = 0L,
    val b: Long = frames,
    val inside: Boolean = false
) {
    init {
        require(frames >= 0 && a in 0..b && b <= frames)
        require(frames == 0L || if (inside) b - a < frames else a < b)
    }

    val cutFrames = if (inside) b - a else 0L
    val cutAt = if (cutFrames == 0L) 0L else a
    val start = if (inside) 0L else a
    val end = if (inside) frames - cutFrames else b
    val duration get() = end - start
    val range get() = CutRange(a, b)

    fun toggle(): TrimSelection = when {
        !inside && a == 0L && b == frames -> TrimSelection(frames, frames / 2, frames / 2, true)
        inside && a == b -> TrimSelection(frames)
        inside -> TrimSelection(frames).changed(a, b)
        else -> copy(inside = true)
    }

    fun changed(left: Long, right: Long): TrimSelection {
        if (inside) {
            val next = when {
                right == b -> range.at(true, left, frames, inside = true)
                left == a -> range.at(false, right, frames, inside = true)
                else -> {
                    val x = left.coerceIn(0, frames)
                    val limit = frames - minOf(MIN_CUT_FRAMES, duration)
                    CutRange(x, right.coerceIn(x, minOf(frames, x + limit)))
                }
            }
            return copy(a = next.start, b = next.end)
        }
        val minimum = minOf(frames, MIN_CUT_FRAMES)
        val last = if (right == b && b >= minimum) b else frames
        val x = left.coerceIn(0, last - minimum)
        return copy(a = x, b = right.coerceIn(x + minimum, frames))
    }

    fun extend(total: Long): TrimSelection {
        if (frames == total) return this
        val follows = b == frames && (!inside || a != b)
        return copy(frames = total, b = if (follows) total else b)
    }

    fun keeps(frame: Long): Boolean =
        frame in 0 until frames && ((frame in a until b) != inside)

    /** Playback order projected onto the editor's full, uncut waveform. */
    fun display(time: Long): Long = if (cutFrames > 0 && time >= a && b < frames) time + cutFrames else time

    /** A seek inside a hole lands on the closest retained sample. */
    fun time(display: Long): Long = when {
        !inside || display < a -> display
        display >= b -> display - cutFrames
        a > 0 && (b == frames || display - a < b - display) -> a - 1
        else -> a
    }

    fun source(time: Long, reverse: Boolean): Long =
        display(if (reverse) start + (end - 1 - time.coerceIn(start, end - 1)) else time)

    fun playback(source: Long, reverse: Boolean): Long {
        val time = time(source).coerceIn(start, end - 1)
        return if (reverse) start + (end - 1 - time) else time
    }

    // Mirroring is its own inverse. Deleted material stays visible in place
    // for later edits, while the two audible pieces reverse as a single track.
    fun mirror(frame: Long): Long = if (keeps(frame)) source(time(frame), true) else frame
}
