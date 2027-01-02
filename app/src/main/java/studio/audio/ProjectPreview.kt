package studio.audio

import kotlin.math.*

/** Peaks for the project browser, computed from the existing overview.
 * This is display data only. Project playback always reads the original. */
internal fun projectWave(wave: FloatArray): IntArray {
    val size = wave.size / 3
    if (size == 0) return IntArray(0)
    val bars = min(72, size)
    return IntArray(bars) { k ->
        val start = k * size / bars
        val end = (k + 1) * size / bars
        var peak = 0f
        for (i in start until end) {
            val value = max(abs(wave[3*i]), abs(wave[3*i+1]))
            if (value.isFinite()) peak = max(peak, value)
        }
        (sqrt(peak.coerceIn(0f, 1f)) * 100).roundToInt()
    }
}

internal fun SavedSession.matchesProject(stored: SavedSession): Boolean {
    val other = notes.alternate
    val theirs = stored.notes.alternate
    return start == stored.start && end == stored.end && removeInside == stored.removeInside &&
        params.contentEquals(stored.params) && stems.matches(stored.stems) &&
        bypass == stored.bypass && keepTail == stored.keepTail && options == stored.options &&
        tags == stored.tags &&
        (track?.startsWith(PROJECT_REF) == true || (repeat == RepeatMode.TRACK) == (stored.repeat == RepeatMode.TRACK)) &&
        bpm == stored.bpm && anchor == stored.anchor && magnetic == stored.magnetic &&
        notes.second == stored.notes.second && notes.cues.entries == stored.notes.cues.entries &&
        (if (other == null || theirs == null) other == theirs else other.same(theirs))
}
