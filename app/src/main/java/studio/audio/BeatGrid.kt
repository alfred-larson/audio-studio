package studio.audio

import kotlin.math.*

/** Positions and BPM are always in the original file's timebase. Playback
 * rate affects the time between clicks, never the source frame of a cut. */
internal data class BeatGrid(
    val bpm: Double,
    val anchor: Double = 0.0,
    val confidence: Double? = null
) {
    companion object {
        const val MIN = 30.0
        const val MAX = 320.0
    }

    init {
        require(bpm in MIN..MAX && anchor.isFinite() && anchor >= 0.0)
        require(confidence == null || confidence in 0.0..1.0)
    }

    val period = 60.0 * SAMPLE_RATE / bpm
    val phase = anchor % period

    fun frame(index: Long) = (phase + period * index).roundToLong()

    fun nearest(target: Long, total: Long): Long {
        if (total <= 0L || target <= 0L) return 0L
        if (target >= total) return total
        val point = frame(((target - phase) / period).roundToLong()).coerceIn(0L, total)
        val closest = minOf(target, total - target)
        return if (abs(point - target) <= closest) point else if (target < total - target) 0L else total
    }

    /** Shift the window inward near the end. Preserve the requested length. */
    fun slice(cursor: Long, beats: Int, total: Long): Pair<Long, Long>? {
        if (beats !in 1..1024 || total < 1L) return null
        val last = floor((total + .499 - phase) / period).toLong() - beats
        if (last < 0L) return null
        val start = ((cursor - phase) / period).roundToLong().coerceIn(0L, last)
        return frame(start) to frame(start + beats).coerceAtMost(total)
    }

    /** A full A → B → A period advances exactly its duration times
     * arithmetic mean rate, including in the curve with held endpoints. */
    fun fit(sweep: SpeedSweep, beats: Int): SpeedSweep? {
        val seconds = 60.0 * beats / (bpm * sweep.mean)
        return if (seconds in .5..60.0) sweep.copy(seconds = seconds) else null
    }

    fun rescale(factor: Double): BeatGrid? {
        val tempo = bpm * factor
        return if (tempo in MIN..MAX) BeatGrid(tempo, anchor) else null
    }
}

/** Pause mode uses the monotonic wall clock. While playing we measure the
 * source cursor itself, so tapping still works under a moving speed curve. */
internal class TapTempo {
    private val intervals = ArrayDeque<Long>(8)
    private var lastTime: Long? = null
    private var lastFrame: Long? = null
    val taps: Int get() = if (lastTime == null) 0 else intervals.size + 1

    fun clear() {
        intervals.clear()
        lastTime = null
        lastFrame = null
    }

    fun tap(nanos: Long, source: Long?, anchor: Long): BeatGrid? {
        val time = lastTime
        val previous = lastFrame
        if (time != null && nanos - time in 0 until 70_000_000L) return null
        lastTime = nanos
        lastFrame = source
        if (time == null || (source == null) != (previous == null) ||
            nanos <= time || nanos - time > 8_100_000_000L) {
            intervals.clear()
            return null
        }
        val elapsed = if (source != null && previous != null) abs(source - previous)
            else ((nanos - time) * (SAMPLE_RATE / 1e9)).roundToLong()
        if (elapsed < 60 * SAMPLE_RATE / BeatGrid.MAX || elapsed > 60 * SAMPLE_RATE / BeatGrid.MIN) {
            intervals.clear()
            return null
        }
        if (intervals.size >= 2 && abs(elapsed - intervals.average()) > intervals.average() * .28) {
            intervals.clear()
        }
        while (intervals.size >= 8) intervals.removeFirst()
        intervals.addLast(elapsed)
        if (intervals.size < 2) return null
        val sorted = intervals.sorted()
        val mean = if (sorted.size >= 5) sorted.subList(1, sorted.lastIndex).average() else sorted.average()
        val tempo = (600.0 * SAMPLE_RATE / mean).roundToLong() / 10.0
        return BeatGrid(tempo.coerceIn(BeatGrid.MIN, BeatGrid.MAX), anchor.coerceAtLeast(0L).toDouble())
    }
}
