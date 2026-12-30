package studio.audio

/** UTF-16 offsets share the index space used by Compose TextLayoutResult. */
internal data class WordMark(val ms: Long, val start: Int)

internal fun Cue.wordAt(ms: Long): Int {
    var lo = 0
    var hi = words.size
    while (lo < hi) {
        val mid = (lo + hi) / 2
        if (words[mid].ms <= ms) lo = mid + 1 else hi = mid
    }
    return if (lo == 0 || words[lo - 1].start >= text.length) -1 else lo - 1
}

internal fun Cue.timeAt(offset: Int): Long {
    val index = offset.coerceIn(0, (text.length - 1).coerceAtLeast(0))
    return words.lastOrNull { it.start <= index }?.ms ?: ms
}

private val inlineTime = Regex("""<(?:(\d{1,3}):)?(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?>""")

private fun millis(hours: String, minutes: String, seconds: String, fraction: String): Long =
    (hours.toLongOrNull() ?: 0L) * 3_600_000 + minutes.toLong() * 60_000 +
        seconds.toLong() * 1000 + fraction.padEnd(3, '0').toLong()

/** Keep only real timing. A normal LRC line never gets made-up word positions.
 * An empty final tag ends the highlight without advancing to the next line. */
internal fun timedCue(
    start: Long, value: String, shift: Long = 0L, end: Long = Long.MAX_VALUE
): Cue {
    if ('<' !in value) return Cue(start, value.trim())
    val all = inlineTime.findAll(value)
    val builder = StringBuilder()
    val tokens = ArrayList<WordMark>()
    var from = 0
    for (match in all) {
        builder.append(value, from, match.range.first)
        val g = match.groupValues
        tokens.add(WordMark(millis(g[1], g[2], g[3], g[4]) + shift, builder.length))
        from = match.range.last + 1
    }
    if (tokens.isEmpty()) return Cue(start, value.trim())
    builder.append(value, from, value.length)
    val drop = builder.indexOfFirst { !it.isWhitespace() }.takeIf { it >= 0 } ?: return Cue(start, "")
    val plain = builder.substring(drop).trimEnd()
    val words = ArrayList<WordMark>()
    for ((time, absolute) in tokens) {
        var index = (absolute - drop).coerceIn(0, plain.length)
        while (index < plain.length && plain[index].isWhitespace()) index++
        // Ignore bad markers rather than splitting a supplementary character.
        if (index in 1 until plain.length && plain[index].isLowSurrogate()) return Cue(start, plain)
        if (time < start || time > end || time < (words.lastOrNull()?.ms ?: start)) return Cue(start, plain)
        if (words.isEmpty() && index != 0) words.add(WordMark(start, 0))
        val last = words.lastOrNull()
        when {
            last?.start == index -> words[words.lastIndex] = WordMark(time, index)
            last?.ms != time -> words.add(WordMark(time, index))
        }
    }
    return Cue(start, plain, if (words.size >= 2 || words.firstOrNull()?.ms != start) words else emptyList())
}

private val timeRange = Regex(
    """^(?:(\d{1,3}):)?(\d{1,2}):([0-5]\d)[.,](\d{1,3})\s+-->\s+""" +
        """(?:(\d{1,3}):)?(\d{1,2}):([0-5]\d)[.,](\d{1,3})(?:\s+.*)?$"""
)
private val styleTag = Regex("""(?i)</?(?:b|i|u|s|font|c|v|ruby|rt|lang)(?:[\s.][^<>]{0,180})?>""")
private val breaks = Regex("""(?i)<br\s*/?>""")

private fun subtitleText(text: String): String = text.replace(breaks, " ")
    .replace(styleTag, "").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&amp;", "&").trim()

/** Read ordinary SRT and WebVTT cue blocks as text. No styles, scripts,
 * external resources or positioning. Silence between two cues is explicit. */
internal fun subtitles(raw: String): TimedText? {
    if ("-->" !in raw) return null
    val rows = raw.removePrefix("\uFEFF").lineSequence().map { it.trim() }.toList()
    val found = ArrayList<Pair<Cue, Long>>()
    var i = 0
    while (i < rows.size) {
        val line = rows[i++]
        if (line.isEmpty()) continue
        if (line == "NOTE" || line.startsWith("NOTE ") || line == "STYLE" || line == "REGION") {
            while (i < rows.size && rows[i].isNotEmpty()) i++
            continue
        }
        val g = timeRange.matchEntire(line)?.groupValues ?: continue
        val start = millis(g[1], g[2], g[3], g[4])
        val end = millis(g[5], g[6], g[7], g[8])
        val text = buildString {
            while (i < rows.size && rows[i].isNotEmpty() && !timeRange.matches(rows[i])) {
                if (isNotEmpty()) append(' ')
                append(rows[i++])
            }
        }
        if (start >= end || text.length !in 1..4096) continue
        val cue = timedCue(start, subtitleText(text), end = end)
        if (cue.text.isNotBlank()) found.add(cue to end)
        if (found.size > 5000) return TimedText(emptyList(), false)
    }
    if (found.isEmpty()) return null
    found.sortBy { it.first.ms }
    val lines = buildList {
        for ((i, pair) in found.withIndex()) {
            val (cue, end) = pair
            add(cue)
            val next = found.getOrNull(i + 1)?.first?.ms
            if (next == null || next > end) add(Cue(end, ""))
        }
    }
    return TimedText(lines, true)
}
