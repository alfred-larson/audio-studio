package studio.audio

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class PlayRequest(
    val track: LibraryTrack,
    val queue: TrackQueue,
    val preview: List<LibraryTrack>,
    val cycle: Boolean = false
)

internal class LibraryNotice(val text: String, val canUndo: Boolean = false)

/** One owner for library mutations. Compose sees immutable snapshots immediately.
 * Disk writes are serialized off the UI thread, including during rapid reordering. */
internal class LibraryShelf(
    private val scope: CoroutineScope,
    private val library: MusicLibrary,
    private val links: LinkVault,
    private val covers: LibraryCovers,
    private val offline: OfflineAudio
) {
    var book by mutableStateOf(MusicBook(), referentialEqualityPolicy())
        private set
    var recent by mutableStateOf(ListeningHistory())
        private set
    var notice by mutableStateOf<LibraryNotice?>(null)
        private set
    var visible by mutableStateOf(ALL_MUSIC)
        private set
    var initialized by mutableStateOf(false)
        private set

    private val ready = CompletableDeferred<Unit>()
    private val writes = Channel<MusicBook>(Channel.CONFLATED)
    private val vaultEdits = Mutex()
    private var undo: MusicBook? = null
    private var timeout: Job? = null
    private var forgotten: String? = null
    private var removedFeed: String? = null

    init {
        scope.launch {
            try {
                val loaded = library.load()
                recent = library.recent(loaded)
                book = loaded
                initialized = true
                ready.complete(Unit)
            } catch (e: Exception) {
                notice = LibraryNotice(appText(R.string.ui_couldnt_open_your_library))
                ready.completeExceptionally(e)
                return@launch
            }
            var written = book.tracks
            for (snapshot in writes) {
                val ok = runCatching { library.save(snapshot, written !== snapshot.tracks) }.getOrDefault(false)
                if (ok) written = snapshot.tracks
                else {
                    notice = LibraryNotice(appText(R.string.ui_couldnt_save_your_library_check_available_storage))
                    delay(1500)
                    writes.trySend(book)
                }
            }
        }
    }

    private fun publish(next: MusicBook) {
        if (next === book || !initialized) return
        book = next
        if (visible !in setOf(ALL_MUSIC, FAVORITES, UP_NEXT) && next.lists.none { it.id == visible }) {
            visible = ALL_MUSIC
        }
        writes.trySend(next)
    }

    suspend fun awaitReady() { ready.await() }

    suspend fun readyEntry(uri: String?): LibraryTrack? {
        uri ?: return null
        if (!initialized) ready.join()
        return book.byId[uri] ?: book.previewById[uri]
    }

    private fun updateHistory(value: ListeningHistory) {
        if (!initialized || recent == value) return
        recent = value
        library.saveRecent(value)
    }

    fun listened(uri: String?) = updateHistory(recent.record(uri, book.byId.keys))

    fun clearHistory(enabled: Boolean) = updateHistory(ListeningHistory(enabled))

    fun readTags(id: String?, tags: ReadTags) {
        if (!initialized || id.isNullOrBlank() || id !in book.byId) return
        val updated = book.withTags(id, tags)
        if (updated === book) return
        undo = undo?.withTags(id, tags)
        publish(updated)
    }

    fun refreshProjects(index: ProjectIndex, deleted: String? = null) {
        if (!initialized) return
        val updated = book.refreshProjects(index, deleted)
        // Undo for a different playlist must not resurrect a deleted project.
        undo = undo?.refreshProjects(index, deleted)
        if (updated === book) return
        val missing = recent.ids.filter { it.startsWith(PROJECT_REF) && it !in updated.byId }
        for (uri in missing) updateHistory(recent.forget(uri))
        publish(updated)
    }

    fun view(id: String) {
        visible = id
    }

    fun dismissNotice() {
        timeout?.cancel()
        timeout = null
        undo = null
        notice = null
        removedFeed?.let { key ->
            removedFeed = null
            scope.launch {
                vaultEdits.withLock {
                    if (book.lists.none { it.feed == key }) runCatching { links.forget(key) }
                }
            }
        }
        val id = forgotten ?: return
        forgotten = null
        if (id !in book.byId) updateHistory(recent.forget(id))
        if (book.byId.containsKey(id) || !(id.startsWith(LINK_REF) ||
            id.startsWith(SERVER_REF) || id.startsWith(DAV_REF) || id.startsWith(ARCHIVE_REF))) return
        scope.launch {
            vaultEdits.withLock {
                if (id !in book.byId) {
                    offline.remove(id)
                    runCatching { links.forget(id) }
                }
            }
        }
    }

    private fun notify(text: String, previous: MusicBook? = null) {
        dismissNotice()
        undo = previous
        notice = LibraryNotice(text, previous != null)
        timeout = scope.launch {
            delay(if (previous == null) 3800L else 8000L)
            dismissNotice()
        }
    }

    fun undoChange() {
        val previous = undo ?: return
        forgotten = null
        removedFeed = null
        dismissNotice()
        publish(previous)
    }

    suspend fun merge(tracks: List<LibraryTrack>, group: String = ALL_MUSIC): Int {
        ready.await()
        val target = group.takeIf { it == FAVORITES || book.lists.any { list -> list.id == it } } ?: ALL_MUSIC
        val previous = book
        val updated = previous.add(tracks, target)
        val count = updated.group(target).size - previous.group(target).size
        if (previous != updated) {
            dismissNotice()
            publish(updated)
        }
        return count
    }

    suspend fun linkedFeed(key: String): UserPlaylist? {
        ready.await()
        return book.lists.firstOrNull { it.feed == key }
    }

    suspend fun feed(playlist: UserPlaylist): PlaylistFeed {
        ready.await()
        val key = requireNotNull(playlist.feed)
        return checkNotNull(links.playlist(key)) { appText(R.string.ui_add_the_m3u_link_again) }
    }

    suspend fun attachFeed(source: PlaylistFeed, label: String, streams: ImportedStreams) {
        ready.await()
        vaultEdits.withLock {
            links.put(streams.entries, source)
            dismissNotice()
            publish(book.importFeed(source, label, streams.entries.map { it.track }))
            view(book.lists.first().id)
        }
    }

    suspend fun refreshFeed(change: PlaylistChange, exact: Boolean) {
        ready.await()
        vaultEdits.withLock {
            check(change.available(book)) { appText(R.string.ui_the_playlist_has_changed_check_for_updates) }
            links.put(change.received.entries)
            val previous = book
            val updated = change.applyTo(previous, exact)
            if (updated === previous) return@withLock
            publish(updated)
            view(change.current.id)
            notify(if (exact) appText(R.string.ui_playlist_updated) else appText(R.string.ui_added) + trackCountText(change.newEntries.size), previous)
        }
    }

    fun disconnectFeed(id: String) {
        val previous = book
        val key = previous.lists.firstOrNull { it.id == id }?.feed ?: return
        publish(previous.disconnectFeed(id))
        notify(appText(R.string.ui_source_disconnected_all_tracks_kept), previous)
        removedFeed = key
    }

    suspend fun saveStreams(entries: List<StreamEntry>, playlist: Boolean): Int {
        ready.await()
        return vaultEdits.withLock {
            links.put(entries)
            val incoming = entries.map { it.track }
            if (!playlist) return@withLock merge(incoming)
            val ids = incoming.map { it.uri }
            val existing = book.lists.firstOrNull { it.ids == ids }
            if (existing != null) {
                view(existing.id)
                return@withLock 0
            }
            var name = appText(R.string.ui_library_shelf_m3u_playlist)
            var suffix = 2
            while (!book.validName(name)) name = appText(R.string.ui_m3u_playlist) + suffix++
            dismissNotice()
            publish(book.create(name, incoming))
            view(book.lists.first().id)
            incoming.size
        }
    }

    fun addFiles(incoming: List<LibraryTrack>, target: String, temporary: Boolean = false) {
        scope.launch {
            val count = merge(incoming, target)
            val result = when {
                incoming.isEmpty() -> appText(R.string.ui_no_audio_files_in_this_folder)
                count == 0 -> appText(R.string.ui_these_tracks_are_already_in_your_library)
                else -> appText(R.string.ui_added) + trackCountText(count)
            }
            notify(if (temporary) appText(R.string.ui_you_may_need_to_grant_file_access, result) else result)
        }
    }

    fun message(text: String) = notify(text)

    fun create(name: String, incoming: List<LibraryTrack>) {
        if (!initialized || !book.validName(name)) return
        val updated = book.create(name, incoming)
        publish(updated)
        view(updated.lists.first().id)
        notify(appText(R.string.ui_playlist_created))
    }

    fun rename(id: String, name: String) {
        if (!book.validName(name, id)) return
        publish(book.rename(id, name))
        notify(appText(R.string.ui_name_updated))
    }

    fun delete(id: String) {
        val previous = book
        publish(previous.delete(id))
        notify(appText(R.string.ui_playlist_deleted_its_tracks_are_still_in), previous)
        removedFeed = previous.lists.firstOrNull { it.id == id }?.feed
    }

    fun toggleLike(track: LibraryTrack) {
        dismissNotice()
        publish(book.toggleLike(track))
    }

    fun addTo(id: String, tracks: List<LibraryTrack>) {
        val previous = book
        val updated = previous.add(tracks, id)
        if (previous == updated) return notify(appText(R.string.ui_already_in_this_playlist))
        publish(updated)
        notify(appText(R.string.ui_added_to, updated.groupName(id)), previous)
    }

    fun remove(group: String, track: LibraryTrack) {
        if (group == UP_NEXT) return
        val previous = book
        publish(previous.remove(group, track.uri))
        val label = when (group) {
            ALL_MUSIC -> appText(R.string.ui_removed_from_my_music)
            FAVORITES -> appText(R.string.ui_removed_from_favorites)
            else -> appText(R.string.ui_removed_from_playlist)
        }
        notify(label, previous)
        if (group == ALL_MUSIC) {
            covers.forget(track.uri)
            forgotten = track.uri
        }
    }

    /** A disk deletion cannot be undone. Invalidate the previous Undo too,
     * otherwise undoing a playlist edit could bring back a dead reference. */
    fun fileDeleted(uris: Set<String>) {
        dismissNotice()
        var next = book
        var history = recent
        for (uri in uris) {
            next = next.remove(ALL_MUSIC, uri)
            history = history.forget(uri)
            covers.forget(uri)
        }
        publish(next)
        updateHistory(history)
        notify(appText(R.string.ui_file_deleted_from_this_device))
    }

    fun move(group: String, id: String, delta: Int) {
        val from = book.group(group).indexOfFirst { it.uri == id }
        dismissNotice()
        publish(book.move(group, from, from + delta))
    }

    fun shuffle(enabled: Boolean, current: String?) {
        dismissNotice()
        publish(book.shuffle(enabled, current))
    }

    fun enqueue(rows: List<LibraryTrack>, current: String?) {
        val previous = book
        val updated = previous.enqueueBlock(rows, current)
        if (previous === updated) return notify(appText(R.string.ui_already_first_in_the_queue))
        publish(updated)
        val count = rows.count { it.uri != current }
        notify(appText(R.string.ui_up_next) + trackCountText(count), previous)
    }

    fun removeSelected(group: String, rows: List<LibraryTrack>) {
        val previous = book
        val updated = previous.removeMembers(group, rows)
        if (previous === updated) return
        publish(updated)
        val label = if (group == FAVORITES) appText(R.string.ui_removed_from_favorites) else appText(R.string.ui_removed_from_playlist)
        notify("$label · " + trackCountText(rows.size), previous)
    }

    fun playNext(track: LibraryTrack, current: String?) {
        if (current == track.uri) return
        val previous = book
        publish(previous.playNext(track, current))
        notify(appText(R.string.ui_library_shelf_next_track, track.title), previous)
    }

    fun choose(track: LibraryTrack, group: String = ALL_MUSIC, album: List<LibraryTrack> = emptyList()): PlayRequest {
        val stays = group == UP_NEXT || (group == book.queue.source && (group != OPEN_ALBUM || album == book.preview))
        val next = if (stays) book else book.playFrom(group, track.uri, album = album)
        return PlayRequest(track, next.queue, next.preview)
    }

    fun playAll(group: String, shuffle: Boolean, album: List<LibraryTrack> = emptyList()): PlayRequest? {
        val next = if (group == UP_NEXT) book else book.playFrom(group, null, shuffle, album)
        return next.lineup.firstOrNull()?.let { PlayRequest(it, next.queue, next.preview, cycle = true) }
    }

    /** Apply a new queue only when the decoder actually supplies audio.
     * Undo the switch on failure unless a later user action changed it. */
    fun activate(request: PlayRequest): (() -> Unit)? {
        val old = book
        if (old.queue == request.queue && old.preview == request.preview) return null
        if (request.queue.source !in setOf(ALL_MUSIC, FAVORITES, OPEN_ALBUM) &&
            old.lists.none { it.id == request.queue.source }) return null
        val updated = old.copy(queue = request.queue, preview = request.preview)
        dismissNotice()
        publish(updated)
        return {
            if (book === updated) publish(old)
        }
    }
}
