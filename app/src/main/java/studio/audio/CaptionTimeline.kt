package studio.audio

import java.util.Locale

internal data class CaptionSpan(val at: Long, val until: Long, val text: String, val words: List<WordMark>)

/**
 * The editor's crop is half-open and uses the original 48 kHz clock.
 * Map each boundary into the rendered file, with precisely the same inverse
 * as the playback engine. Echo / reverb tails have no new words.
 */
internal fun TimedText.rendered(
    start: Long, end: Long, params: DoubleArray, correction: Int
): List<CaptionSpan> {
    require(start >= 0L && end > start)
    if (!synced) return emptyList()
    val backwards = params[Param.REVERSE] > .5
    val curve = SpeedSweep.active(params)
    val length = end - start
    fun frame(ms: Long) = ((ms + correction) * (SAMPLE_RATE / 1000)).coerceIn(start, end)
    fun whenPlayed(position: Long): Long {
        val x = position.coerceIn(0, length).toDouble()
        val elapsed = curve?.elapsed(x) ?: (x / params[Param.SPEED])
        return (elapsed * 1000.0 / SAMPLE_RATE + .5).toLong()
    }
    val out = ArrayList<CaptionSpan>()
    for ((i, cue) in lines.withIndex()) {
        if (cue.text.isBlank()) continue
        val first = frame(cue.ms)
        val last = lines.getOrNull(i + 1)?.let { frame(it.ms) } ?: end
        if (first >= last) continue
        val a = whenPlayed(if (backwards) end - last else first - start)
        val b = whenPlayed(if (backwards) end - first else last - start)
        if (a == b) continue
        // An LRC player can't highlight words right to left in time. Keep
        // complete readable lines in reverse order when audio is reversed.
        val words: List<WordMark> = if (backwards || cue.words.isEmpty()) emptyList() else buildList {
            for (word in cue.words) {
                val pos = frame(word.ms)
                if (pos >= last || word.start >= cue.text.length) break
                val at = whenPlayed(pos - start)
                if (at >= b) break
                if (isNotEmpty() && last().ms == at) continue
                add(WordMark(at, word.start))
            }
        }
        out.add(CaptionSpan(a, b, cue.text, words))
    }
    if (backwards) out.reverse()
    return out
}

internal fun List<CaptionSpan>.toLrc(): String = buildString {
    var previous: Long? = null
    for (cue in this@toLrc) {
        if (previous != null && previous < cue.at) appendLine(timedRow(previous, ""))
        append(timedRow(cue.at, ""))
        var position = 0
        for (word in cue.words) {
            if (word.start !in position until cue.text.length) continue
            append(cue.text, position, word.start)
            if (word.ms != cue.at || word.start > 0) {
                val marker = timedRow(word.ms, "")
                append('<').append(marker, 1, marker.lastIndex).append('>')
            }
            position = word.start
        }
        append(cue.text, position, cue.text.length).append('\n')
        previous = cue.until
    }
    if (previous != null) appendLine(timedRow(previous, ""))
}

private fun srtTime(ms: Long) = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
    ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)

internal fun List<CaptionSpan>.toSrt(): String = buildString {
    for ((i, cue) in this@toSrt.withIndex()) {
        appendLine(i + 1)
        append(srtTime(cue.at)).append(" --> ").appendLine(srtTime(cue.until))
        appendLine(cue.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
        appendLine()
    }
}
