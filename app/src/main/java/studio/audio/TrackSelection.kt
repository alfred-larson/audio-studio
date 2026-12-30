package studio.audio

/** Selection belongs to one list and one query. Ordered results are always
 * derived from that list. A stale ID is never passed on to an action. */
internal class TrackSelection(
    val ids: Set<String> = emptySet(),
    private val anchor: String? = null
) {
    fun toggle(uri: String): TrackSelection =
        if (uri in ids) TrackSelection(ids - uri, if (anchor == uri) null else anchor)
        else TrackSelection(ids + uri, uri)

    fun range(rows: List<LibraryTrack>, end: Int): TrackSelection {
        if (end !in rows.indices) return this
        val start = anchor?.let { id -> rows.indexOfFirst { it.uri == id } } ?: -1
        val next = rows[end].uri
        if (start < 0) return TrackSelection(ids + next, next)
        val extended = ids.toMutableSet()
        for (i in minOf(start, end)..maxOf(start, end)) extended.add(rows[i].uri)
        return TrackSelection(extended, next)
    }

    fun all(rows: List<LibraryTrack>) = TrackSelection(rows.mapTo(HashSet()) { it.uri })

    fun chosen(rows: List<LibraryTrack>) = rows.filter { it.uri in ids }
}

/** Move the block to the front of the upcoming queue. Re-selecting a track
 * moves it rather than duplicating it. No change to saved playlist order. */
internal fun MusicBook.enqueueBlock(rows: List<LibraryTrack>, current: String?): MusicBook {
    val chosen = LinkedHashSet<String>()
    for (row in rows) {
        val key = row.uri
        if (key != current && (key in byId || key in previewById)) chosen.add(key)
    }
    if (chosen.isEmpty()) return this
    val known = lineup.mapTo(HashSet()) { it.uri }
    val order = lineup.mapNotNullTo(ArrayList()) { if (it.uri in chosen) null else it.uri }
    order.addAll(order.indexOf(current) + 1, chosen)
    val extras = queue.extras + chosen.filterNot { it in known }
    if (extras == queue.extras && order == lineup.map { it.uri }) return this
    return copy(queue = queue.copy(order = order, extras = extras))
}

/** This batch operation edits membership only. Originals, the library,
 * offline copies, and manually added queue entries stay in place. */
internal fun MusicBook.removeMembers(group: String, rows: List<LibraryTrack>): MusicBook {
    if (rows.isEmpty() || group == ALL_MUSIC || group == UP_NEXT || group == OPEN_ALBUM) return this
    val selected = rows.mapTo(HashSet()) { it.uri }
    fun remaining(ids: List<String>) = ids.filterNot { it in selected }
    if (group == FAVORITES) {
        val next = remaining(likes)
        return if (next.size == likes.size) this else copy(likes = next)
    }
    val list = lists.firstOrNull { it.id == group } ?: return this
    val next = remaining(list.ids)
    return if (next.size == list.ids.size) this
        else copy(lists = lists.map { if (it === list) it.copy(ids = next) else it })
}
