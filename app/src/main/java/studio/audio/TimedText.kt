package studio.audio

internal data class Cue(val ms: Long, val text: String, val words: List<WordMark> = emptyList())

internal data class TimedText(val lines: List<Cue>, val synced: Boolean) {
    fun indexAt(time: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].ms <= time) lo = mid + 1 else hi = mid
        }
        return lo - 1
    }
}

private val stamp = Regex("""\[(\d{1,4}):([0-5]?\d)(?:[.:](\d{1,3}))?]""")
private val metadata = Regex("""(?i)^\[(ar|ti|al|by|length|offset|re|ve|au):.*]$""")

// Earlier versions saved the first of these labels as if it were the song.
// Only reject a label when there is no other text anywhere in the record.
private val noLyricsLabels = setOf("инструментальная композиция", "инструментал", "instrumental", "instrumental track")

internal fun hasLyricsText(raw: String): Boolean = parseLyrics(raw).lines.any {
    it.text.isNotBlank() && it.text.trim(' ', '[', ']', '(', ')', '.').lowercase() !in noLyricsLabels
}

internal fun parseLyrics(raw: String): TimedText {
    val invalid = TimedText(emptyList(), false)
    if (raw.length > 128_000 || raw.count { it == '\n' } > 5000) return invalid
    subtitles(raw)?.let { return it }
    var expanded = 0
    val offset = Regex("""(?i)\[offset:\s*([+-]?\d{1,8})]""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val timed = ArrayList<Cue>()
    val plain = ArrayList<Cue>()
    for (row in raw.removePrefix("\uFEFF").lineSequence()) {
        val line = row.trim()
        if (line.length > 4096) return invalid
        if (line.isEmpty() || metadata.matches(line)) continue
        val text = stamp.replace(line, "").trim()
        var first: Long? = null
        for (match in stamp.findAll(line)) {
            expanded += text.length
            if (expanded > 512_000 || timed.size >= 5000) return invalid
            val (minutes, seconds, fraction) = match.destructured
            val ms = minutes.toLong() * 60000 + seconds.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
            if (first == null) first = ms
            timed.add(timedCue(ms - offset, text, ms - first - offset))
        }
        if (first == null) plain.add(Cue(0, text))
    }
    return if (timed.isEmpty()) TimedText(plain, false) else TimedText(timed.sortedBy { it.ms }, true)
}

internal fun cleanSongName(input: String): String = input.replace('_', ' ')
    .replace(Regex("""(?i)\s*[\[(](?:www\.)?(?:mp3\.mn|lightaudio\.ru|official [^)\]]*|lyrics(?: and translation)?|music video|audio|HD[^)\]]*)[\])]"""), "")
    .replace(Regex("""\s+"""), " ").trim()

internal fun timedRow(ms: Long, line: String): String =
    "[%02d:%02d.%03d]%s".format(java.util.Locale.ROOT, ms / 60000, ms / 1000 % 60, ms % 1000, line)
