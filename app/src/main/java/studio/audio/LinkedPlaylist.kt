package studio.audio

import okhttp3.HttpUrl

private const val FEED_REF = "studio:feed/"
private val validFeed = Regex("studio:feed/[A-Za-z0-9_-]{43}")
internal fun feedKey(value: String?) = value?.takeIf(validFeed::matches)

/** The manifest can contain an expiring access signature. Only its opaque
 * key is kept in MusicBook; the original address belongs in LinkVault. */
internal class PlaylistFeed private constructor(val address: HttpUrl) {
    val key = FEED_REF + urlKey(address)

    companion object {
        fun create(url: HttpUrl): PlaylistFeed {
            require(playlistLink(url.toString()) != null)
            return PlaylistFeed(url.newBuilder().fragment(null).build())
        }
    }
}

internal fun MusicBook.importFeed(
    source: PlaylistFeed, label: String, songs: List<LibraryTrack>
): MusicBook {
    require(lists.none { it.feed == source.key }) { localText("Этот источник уже подключён", "This source is already connected", "Це джерело вже під’єднано") }
    require(songs.isNotEmpty())
    val base = playlistName(label).ifEmpty { localText("Плейлист M3U", "M3U playlist", "Плейлист M3U") }
    var name = base
    var i = 2
    while (!validName(name)) {
        val suffix = " " + i++
        name = base.take(PLAYLIST_NAME_LIMIT - suffix.length).trimEnd() + suffix
    }
    val added = create(name, songs)
    return added.copy(lists = listOf(added.lists.first().copy(feed = source.key)) + added.lists.drop(1))
}

internal fun MusicBook.disconnectFeed(id: String): MusicBook = copy(lists = lists.map {
    if (it.id == id) it.copy(feed = null) else it
})

/** A check only reads the playlist. Nothing changes until the user chooses
 * a strategy. Even an exact refresh leaves other playlists, likes, the
 * library and its local copies intact. Track identity is the full URL. */
internal class PlaylistChange(
    val current: UserPlaylist, val host: String, val received: ImportedStreams
) {
    private val entries = received.entries.distinctBy { it.track.uri }
    private val order = entries.map { it.track.uri }
    val newEntries = current.ids.toHashSet().let { set -> entries.filterNot { it.track.uri in set } }
    val missing = order.toHashSet().let { set -> current.ids.count { it !in set } }
    val changed = current.ids != order
    val count = order.size

    init {
        require(feedKey(current.feed) != null && count > 0)
    }

    fun available(book: MusicBook) = book.lists.any { it == current }

    fun applyTo(book: MusicBook, exact: Boolean): MusicBook {
        require(available(book)) { localText("Плейлист изменился. Проверьте обновления ещё раз", "The playlist has changed. Check for updates again", "Плейлист змінився. Перевірте оновлення ще раз") }
        if (!changed || !exact && newEntries.isEmpty()) return book
        val withSongs = book.add(entries.map { it.track })
        val next = if (exact) order else current.ids + newEntries.map { it.track.uri }
        val queue = withSongs.queue
        return withSongs.copy(
            lists = withSongs.lists.map { if (it.id == current.id) it.copy(ids = next) else it },
            queue = if (exact && queue.source == current.id && !queue.shuffle)
                queue.copy(order = emptyList()) else queue
        )
    }
}
