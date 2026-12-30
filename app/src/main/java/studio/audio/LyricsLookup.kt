package studio.audio

import kotlin.math.abs

internal data class SongInfo(
    val title: String, val artist: String, val duration: Double,
    val inferredOrder: Boolean = false
) {
    val query get() = "$artist $title".trim()
    fun reversed() = copy(title = artist, artist = title, inferredOrder = false)
}

internal data class LyricsChoice(
    val info: SongInfo, val album: String, val id: Long, val synced: Boolean, val instrumental: Boolean
)

private val separator = Regex("""(?:\s+-\s+|\s*[–—]\s*)""")
private val trackNumber = Regex("""^(?:\d{1,2}[.)]\s+|\d{1,2}\s+-\s+(?=.+\s+-\s+))""")
private val uploadNote = Regex("""(?i)\s*[\[(](?:(?:feat\.?|ft\.?|featuring|prod\.?)\s+[^)\]]+|\d{2,3}\s*kbps|lyric video|visuali[sz]er)[)\]]\s*$""")
private val topic = Regex("""(?i)\s+-\s+topic$""")
private fun String.forLookup() = cleanSongName(this).replace(uploadNote, "").trim()
private val extension = Regex("""(?i)\.(?:mp3|wav|ogg|m4a|opus|flac|aac|webm|mka|wma|mp4|aiff?)$""")
private fun String.normalized() = cleanSongName(this).lowercase().filter { it.isLetterOrDigit() }
private fun same(a: String, b: String) = a.equals(b, true) ||
    a.normalized().let { it.isNotBlank() && it == b.normalized() }

internal fun identifySong(filename: String, titleTag: String?, artistTag: String?, duration: Double): SongInfo {
    val filenameOnly = filename.replace(extension, "").forLookup().replace(trackNumber, "")
    val title = titleTag.orEmpty().forLookup().ifBlank { filenameOnly }
    val artist = cleanSongName(artistTag.orEmpty()).replace(topic, "").takeUnless {
        it.lowercase() in setOf("unknown", "<unknown>", "unknown artist", "неизвестный исполнитель")
    }.orEmpty()
    val parts = title.split(separator)
    if (artist.isNotEmpty()) {
        // Both "Artist – Title" and "Title – Artist" occur in title tags.
        val bareTitle = when {
            parts.size > 1 && same(parts.first(), artist) -> parts.drop(1).joinToString(" - ")
            parts.size > 1 && same(parts.last(), artist) -> parts.dropLast(1).joinToString(" - ")
            else -> title
        }
        return SongInfo(bareTitle, artist, duration)
    }
    val fileParts = filenameOnly.split(separator, limit = 2)
    if (fileParts.size == 2 && !titleTag.isNullOrBlank()) {
        if (same(fileParts.last(), title)) return SongInfo(title, fileParts.first(), duration)
        if (same(fileParts.first(), title)) return SongInfo(title, fileParts.last(), duration)
    }
    return if (parts.size == 1) SongInfo(title, "", duration)
        else SongInfo(parts.drop(1).joinToString(" - "), parts.first(), duration, inferredOrder = true)
}

internal data class LyricsMatch(
    val choices: List<LyricsChoice>, val selected: LyricsChoice? = null, val reversed: Boolean = false,
    val missingText: Boolean = false, val text: String? = null
)

private val collaborators = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring|&|x)\s+|\s*[,;]\s*""")
private val alternateName = Regex("""^(.+?)\s+[（(]([^()（）]+)[)）]$""")

private fun artistMatches(expected: String, actual: String): Boolean {
    if (same(expected, actual)) return true
    // Names in two scripts can occur together in the same artist field.
    fun names(value: String): Set<String> {
        val main = value.split(collaborators, limit = 2).first()
        val forms = alternateName.matchEntire(main)?.groupValues ?: listOf(main)
        return forms.map { it.normalized() }.filter { it.isNotBlank() }.toSet()
    }
    return names(expected).intersect(names(actual)).isNotEmpty()
}

// The public keyword search tolerates missing words, unlike track_name.
// Never trust the field where a keyword hit: compare against trackName itself.
private val words = Regex("""[\p{L}\p{N}]+""")
private val articles = setOf("a", "an", "the")
private fun String.tokens() = words.findAll(lowercase()).map { it.value }.toList()

private fun sameTitle(expected: String, actual: String): Boolean {
    if (same(expected, actual) || same(expected.forLookup(), actual.forLookup())) return true
    val left = expected.tokens() - articles
    return left.size >= 2 && left == actual.tokens() - articles
}

private fun sameLength(song: SongInfo, other: SongInfo) = song.duration > 0 && other.duration > 0 &&
    abs(other.duration - song.duration) <= 2.5

// One changed or missing word, or two words transposed. A fuzzy hit needs
// confirmation from the actual track length as well as a strong word match.
private fun closeTitle(song: SongInfo, hit: SongInfo): Boolean {
    if (!sameLength(song, hit)) return false
    val a = song.title.tokens().toSet()
    val b = hit.title.tokens().toSet()
    val shared = (a intersect b).size
    return shared >= 3 && shared >= maxOf(a.size, b.size) - 1
}

internal fun manualLyricsChoices(query: String, rows: List<LyricsChoice>, duration: Double): LyricsMatch {
    // Keyword searches can also hit the album or the artist alone.
    val exact = rows.filter { sameTitle(query, it.info.title) || same(query, it.info.query) ||
        same(query, it.info.reversed().query) }
    val matches = exact.ifEmpty { rows }
    val choices = matches.filterNot { it.instrumental }.sortedWith(
        compareBy<LyricsChoice> { abs(it.info.duration - duration) > 2.5 }
            .thenByDescending { it.synced }.thenBy { abs(it.info.duration - duration) })
    return LyricsMatch(choices, missingText = choices.isEmpty() && matches.isNotEmpty())
}

internal suspend fun findAutomaticLyrics(
    song: SongInfo, read: (suspend (LyricsChoice) -> String)? = null,
    byTitle: (suspend (String) -> List<LyricsChoice>)? = null,
    lookup: suspend (title: String, artist: String) -> List<LyricsChoice>
): LyricsMatch {
    if (song.title.isBlank()) return LyricsMatch(emptyList())
    val variants = if (song.inferredOrder) listOf(song, song.reversed()) else listOf(song)
    val emptyRecords = mutableSetOf<Long>()
    val suggestions = mutableListOf<LyricsChoice>()
    var emptyIndex: Int? = null

    fun available(rows: List<LyricsChoice>) = rows.filterNot { it.instrumental || it.id in emptyRecords }

    // A record can identify a recording without supplying words. Do not let
    // either a flag or an empty /get response hide the next usable record.
    suspend fun select(rows: List<LyricsChoice>, index: Int): LyricsMatch? {
        for (row in rows) {
            if (row.instrumental || row.id in emptyRecords || !sameLength(song, row.info)) continue
            val text = read?.invoke(row)
            if (text != null && !hasLyricsText(text)) {
                emptyRecords.add(row.id)
                continue
            }
            return LyricsMatch(available(rows), row, reversed = index == 1, text = text)
        }
        return null
    }

    if (song.artist.isNotBlank()) {
        val both = lookup(song.title, song.artist)
        for ((index, variant) in variants.withIndex()) {
            val matches = both.filter {
                sameTitle(variant.title, it.info.title) && artistMatches(variant.artist, it.info.artist) &&
                    sameLength(song, it.info)
            }.sortedByDescending { it.synced }
            select(matches, index)?.let { return it }
            if (matches.isNotEmpty() && emptyIndex == null) emptyIndex = index
        }
    }

    // Check both possible title fields for untagged files. Preserve provider
    // order, but never silently attach a clearly different recording.
    val knownOrder = emptyIndex
    val crowded = mutableListOf<Int>()
    for ((index, variant) in variants.withIndex()) {
        if (knownOrder != null && index != knownOrder) continue
        val rows = lookup(variant.title, "")
        val matches = rows.filter { sameTitle(variant.title, it.info.title) }
        // A filename can be in either order. If this field overwhelmingly
        // describes an artist, do not dig for unrelated homonymous songs.
        val likelyArtist = variant.artist.isNotBlank() && song.inferredOrder &&
            rows.count { artistMatches(variant.title, it.info.artist) } > matches.size
        if (rows.size >= 20 && !likelyArtist) crowded.add(index)
        select(matches, index)?.let { return it }
        if (matches.any { sameLength(song, it.info) }) emptyIndex = index
        suggestions.addAll(matches)
    }

    // LRCLIB caps keyword results at 20, including hits on album/artist.
    // Only spend another request when the first page was full.
    if (byTitle != null && emptyIndex == null) for (index in crowded) {
        val title = variants[index].title
        val matches = byTitle(title).filter { sameTitle(title, it.info.title) }
        select(matches, index)?.let { return it }
        suggestions.addAll(matches)
        if (matches.any { sameLength(song, it.info) }) {
            emptyIndex = index
            break
        }
    }

    // When the exact title and length exist, a fuzzy hit for a different
    // title must never take the place of the missing lyrics.
    if (emptyIndex != null) {
        val exact = suggestions.filter { sameTitle(variants[emptyIndex].title, it.info.title) }
        return LyricsMatch(available(exact).distinctBy { it.id }, reversed = emptyIndex == 1, missingText = true)
    }
    for ((index, variant) in variants.withIndex()) {
        val tokens = variant.title.tokens()
        if (tokens.size < 4) continue
        val count = minOf(4, tokens.size / 2)
        val fragments = listOf(tokens.take(count), tokens.takeLast(count)).distinct()
        for (fragment in fragments) {
            val hits = lookup(fragment.joinToString(" "), "")
            select(hits.filter { closeTitle(variant, it.info) }, index)?.let { return it }
        }
    }
    return LyricsMatch(available(suggestions).distinctBy { it.id })
}
