package studio.audio

import java.util.Locale
import kotlin.math.abs

private const val english = "qwertyuiop[]asdfghjkl;'zxcvbnm,."
private const val russian = "йцукенгшщзхъфывапролджэячсмитьбю"

private fun swappedLayout(raw: String): String? {
    val term = raw.lowercase(Locale.ROOT)
    if (term.count { it.isLetter() } < 3) return null
    val rus = term.any { it in russian }
    val eng = term.any { it in 'a'..'z' }
    if (rus == eng) return null
    val from = if (rus) russian else english
    val to = if (rus) english else russian
    return searchKey(buildString(term.length) {
        for (c in term) append(to.getOrNull(from.indexOf(c)) ?: c)
    }).takeIf { it.length >= 3 }
}

private val syllables = arrayOf(
    "a", "b", "v", "g", "d", "e", "zh", "z", "i", "i", "k", "l", "m", "n", "o", "p",
    "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya"
)

/** A secondary spelling for names such as c0ncern and split artist names.
 * Literal hits come first. Never send these spellings to a remote service. */
private fun aliases(text: String): String {
    if (text.none { it in 'а'..'я' || it in "013457" }) return text
    return buildString(text.length) {
        for (c in text) when (c) {
            in 'а'..'я' -> append(syllables[c - 'а'])
            '0' -> append('o')
            '1' -> append('i')
            '3' -> append('e')
            '4' -> append('a')
            '5' -> append('s')
            '7' -> append('t')
            else -> append(c)
        }
    }
}

internal class SearchFields(track: LibraryTrack) {
    val title = searchKey(track.title)
    val artist = searchKey(track.artist)
    val text = listOf(title, artist, searchKey(track.album), searchKey(track.folder),
        if (track.tagTitle.isBlank()) "" else searchKey(track.name.withoutAudioExtension()))
        .filter(String::isNotBlank).joinToString(" ")
    val compact = text.replace(" ", "")
    val alternative = aliases(compact)
}

// Compare against a whole word. One insertion, deletion, substitution or
// neighboring transposition is enough. Never allocate a full edit matrix.
private fun nearWord(query: String, text: String, begin: Int, end: Int): Boolean {
    val n = end - begin
    if (abs(query.length - n) > 1) return false
    var i = 0
    while (i < n && i < query.length && query[i] == text[begin + i]) i++
    if (i == n || i == query.length) return true
    if (n != query.length) {
        val skipQuery = if (n < query.length) 1 else 0
        return query.regionMatches(i + skipQuery, text, begin + i + 1 - skipQuery, minOf(n, query.length) - i)
    }
    if (query.regionMatches(i + 1, text, begin + i + 1, n - i - 1)) return true
    return i + 1 < n && query[i] == text[begin + i + 1] && query[i + 1] == text[begin + i] &&
        query.regionMatches(i + 2, text, begin + i + 2, n - i - 2)
}

private fun String.hasSimilarWord(word: String): Boolean {
    var from = 0
    while (from < length) {
        val to = indexOf(' ', from).takeIf { it >= 0 } ?: length
        if (nearWord(word, this, from, to)) return true
        from = to + 1
    }
    return false
}

internal class LibraryQueryText(input: String) {
    private val raw = input.trim().take(180)
    private val key = searchKey(raw)
    private val words = key.split(' ').filter(String::isNotEmpty).take(16)
    private val compact = key.replace(" ", "")
    private val alternative = aliases(compact).takeIf { raw.count(Char::isLetter) >= 3 && it.length >= 4 }
    private val swapped = swappedLayout(raw)?.replace(" ", "")

    val empty get() = raw.isEmpty()

    fun score(track: LibraryTrack, filename: String = ""): Int {
        if (empty) return 0
        if (key.isEmpty()) return if (raw in track.name || raw in track.artist) 1 else -1
        val doc = track.searchFields
        if (doc.title == key) return 0
        if (doc.artist == key) return 1
        if (doc.title.startsWith(key)) return 2
        if (doc.artist.startsWith(key)) return 3
        if (key in doc.title || key in doc.artist) return 4
        if (words.all { it in doc.text || it in filename }) return 5
        if (compact.length >= 3 && compact in doc.compact) return 6
        if (swapped != null && swapped in doc.compact) return 7
        if (alternative != null && alternative in doc.alternative) return 8
        // Never reinterpret track numbers, dates or short names as typos.
        if (words.size !in 1..5) return -1
        var miss = false
        for (word in words) {
            if (word in doc.text || word in filename) continue
            if (miss || word.length !in 5..36 || !word.all(Char::isLetter) ||
                !(doc.text.hasSimilarWord(word) || filename.hasSimilarWord(word))) return -1
            miss = true
        }
        return if (miss) 9 else -1
    }

    /** Keep device tab sort order. Approximate hits only fill an empty page. */
    fun <T> filter(items: List<T>, score: (T) -> Int): List<T> {
        if (empty) return items
        val direct = ArrayList<T>()
        val nearby = ArrayList<T>()
        for (item in items) {
            when (score(item)) {
                -1 -> Unit
                9 -> if (direct.isEmpty()) nearby.add(item)
                else -> direct.add(item)
            }
        }
        return direct.ifEmpty { nearby }
    }
}

internal fun LibraryTrack.searchDetail(saved: Boolean): String {
    val source = when {
        uri.startsWith(PROJECT_REF) -> localText("Проект", "Project", "Проєкт")
        saved -> localText("Моя музыка", "My music", "Моя музика")
        uri.startsWith(DAV_REF) -> "WebDAV"
        uri.startsWith(JELLY_REF) -> "Jellyfin"
        uri.startsWith(SERVER_REF) -> localText("Мой сервер", "My server", "Мій сервер")
        else -> localText("На устройстве", "On device", "На пристрої")
    }
    return listOf(source, artist.ifBlank { album }, durationLabel(seconds))
        .filter(String::isNotBlank).joinToString(" · ")
}

internal class SearchResults(val items: List<LibraryTrack>, val approximate: Boolean = false)

private class RankedTracks(query: String, private val checkpoint: () -> Unit) {
    val term = LibraryQueryText(query)
    private val lists = Array(10) { ArrayList<LibraryTrack>() }
    private var matched = false
    private var index = 0

    fun add(track: LibraryTrack, score: Int = term.score(track)) {
        if (index++ % 96 == 0) checkpoint()
        if (score < 0 || score == 9 && matched) return
        lists[score].add(track)
        if (score != 9) matched = true
    }

    fun results() = if (!matched) SearchResults(lists.last(), approximate = lists.last().isNotEmpty())
        else SearchResults(buildList { for (index in 0..8) addAll(lists[index]) })
}

internal fun List<LibraryTrack>.ranked(query: String, checkpoint: () -> Unit = {}): SearchResults {
    if (query.isBlank() || isEmpty()) return SearchResults(this)
    val rank = RankedTracks(query, checkpoint)
    for (track in this) rank.add(track)
    return rank.results()
}

/** One ranking across local sources. Saved titles win on identical URIs.
 * Keep recordings with different IDs distinct even if the labels match.
 * Remote pages are already in memory. No request is made while typing. */
internal fun searchSources(
    query: String, saved: List<LibraryTrack>, projects: List<LibraryTrack>,
    phone: DeviceIndex?, opened: List<List<LibraryTrack>>, checkpoint: () -> Unit = {}
): SearchResults {
    if (query.isBlank()) return SearchResults(emptyList())
    val seen = HashSet<String>()
    val rank = RankedTracks(query, checkpoint)
    fun visit(list: List<LibraryTrack>) {
        for (track in list) {
            if (!seen.add(track.uri)) continue
            val score = rank.term.score(track)
            // A saved name may differ from both the phone's title and its
            // original filename. Keep the saved label when either one matches.
            val alt = if (score == -1 || score == 9) phone?.musicByUri?.get(track.uri)?.match(rank.term) ?: -1 else -1
            rank.add(track, if (alt >= 0) alt else score)
        }
    }
    visit(saved)
    visit(projects)
    if (phone != null) {
        for (entry in phone.music) {
            if (seen.add(entry.track.uri)) rank.add(entry.track, entry.match(rank.term))
        }
    }
    for (list in opened) visit(list)
    return rank.results()
}

internal fun List<LibraryTrack>.matches(query: String) = ranked(query).items
