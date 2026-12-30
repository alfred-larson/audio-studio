package studio.audio

/** Views of the saved library. These don't alter the user's playlists, the
 * playing order or the indices of tracks in the original library. */
internal enum class CollectionKind(private val caption: StudioLabel) {
    ALBUM(StudioLabel("Альбомы", "Albums", "Альбоми")), ARTIST(StudioLabel("Исполнители", "Artists", "Виконавці")), FOLDER(StudioLabel("Папки", "Folders", "Папки")), SOURCE(StudioLabel("Источники", "Sources", "Джерела"));

    val label: String get() = caption.text
}

internal enum class CollectionOrder(private val caption: StudioLabel) {
    NAME(StudioLabel("По названию", "By name", "За назвою")), COUNT(StudioLabel("Больше треков", "Most tracks", "Спочатку з більшою кількістю треків")), LENGTH(StudioLabel("Дольше звучат", "Longest first", "Спочатку найдовші"));

    val label: String get() = caption.text
}

private val numbers = Regex("[0-9]{1,14}")
private fun String.sortKey() = numbers.replace(groupKey()) { it.value.padStart(14, '0') }

internal class MusicCollection(
    val key: String, val title: String, val subtitle: String, val songs: List<LibraryTrack>,
    internal val unnamed: Boolean
) {
    val seconds = songs.sumOf { it.seconds.toLong() }
    val complete = songs.all { it.seconds > 0 }
    internal val sort by lazy { title.sortKey() }
    internal val text by lazy { searchKey("$title $subtitle") }
}

private fun LibraryTrack.collectionId(kind: CollectionKind): String = when (kind) {
    CollectionKind.ALBUM -> if (album.isBlank()) "" else albumKey()
    CollectionKind.ARTIST -> artist.groupKey()
    CollectionKind.FOLDER -> if (folder.isBlank()) "" else origin() + "\u0000" + folder
    CollectionKind.SOURCE -> origin()
}

private fun describeCollection(
    kind: CollectionKind, key: String, items: List<LibraryTrack>
): MusicCollection {
    val first = items.first()
    val missing = key.isBlank()
    val title = when (kind) {
        CollectionKind.ALBUM -> first.album.trim().ifBlank { localText("Без альбома", "Unknown album", "Невідомий альбом") }
        CollectionKind.ARTIST -> first.artist.trim().ifBlank { localText("Без исполнителя", "Unknown artist", "Невідомий виконавець") }
        CollectionKind.FOLDER -> first.folder.trimEnd('/').substringAfterLast('/').ifBlank { localText("Без папки", "No folder", "Без папки") }
        CollectionKind.SOURCE -> first.origin().ifBlank { localText("Другие записи", "Other recordings", "Інші записи") }
    }
    val label = when {
        missing -> ""
        kind == CollectionKind.ALBUM -> {
            val main = first.artist.groupKey()
            if (items.any { it.artist.groupKey() != main }) localText("Разные исполнители", "Various artists", "Різні виконавці") else first.artist.trim()
        }
        kind == CollectionKind.FOLDER -> listOf(first.origin(), first.folder.trimEnd('/').substringBeforeLast('/', ""))
            .filter { it.isNotBlank() && it != title }.joinToString(" · ")
        else -> ""
    }
    val songs = if (kind == CollectionKind.ALBUM && !missing) items.inTrackOrder() else items
    return MusicCollection(key, title, label, songs, missing)
}

/** Index only the requested section. A search by track finds its collection
 * without hiding the other tracks on the album. Unknown tags sort last. */
internal class CollectionIndex(
    tracks: List<LibraryTrack>, kind: CollectionKind, offline: Set<String>? = null, checkpoint: () -> Unit = {}
) {
    val entries: Map<String, MusicCollection>
    init {
        val byKey = linkedMapOf<String, MutableList<LibraryTrack>>()
        val seen = hashSetOf<String>()
        for ((i, track) in tracks.withIndex()) {
            if (i % 96 == 0) checkpoint()
            if (track.uri.isBlank() || !seen.add(track.uri) || (offline != null && !track.onDevice(offline))) continue
            byKey.getOrPut(track.collectionId(kind)) { mutableListOf() }.add(track)
        }
        var n = 0
        entries = byKey.mapValues { (id, items) ->
            if (++n % 96 == 0) checkpoint()
            describeCollection(kind, id, items)
        }
        checkpoint()
    }

    fun results(
        query: String, order: CollectionOrder, checkpoint: () -> Unit = {}
    ): List<MusicCollection> {
        val label = searchKey(query)
        val term = LibraryQueryText(query)
        val tracks = entries.values.toList()
        var i = 0
        val found = term.filter(tracks) { group ->
            if (i++ % 96 == 0) checkpoint()
            if (label.isNotBlank() && label in group.text) return@filter 0
            var best = -1
            for (song in group.songs) {
                if (i++ % 96 == 0) checkpoint()
                val score = term.score(song)
                if (score >= 0) {
                    best = score
                    if (best < 9) break
                }
            }
            best
        }
        checkpoint()
        val sort = compareBy<MusicCollection> { it.unnamed }
        val ordered = when (order) {
            CollectionOrder.NAME -> sort
            CollectionOrder.LENGTH -> sort.thenByDescending { it.seconds }
            CollectionOrder.COUNT -> sort.thenByDescending { it.songs.size }
        }
        return found.sortedWith(ordered.thenBy { it.sort }.thenBy { it.subtitle }).also { checkpoint() }
    }
}
