package studio.audio

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal class LibraryImports(
    private val app: Context,
    private val scope: CoroutineScope,
    private val shelf: LibraryShelf,
    private val client: CatalogClient
) {
    var working by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var change by mutableStateOf<PlaylistChange?>(null)
        private set
    private var job: Job? = null

    fun clearNotice() { notice = null }

    fun add(tracks: List<LibraryTrack>) = run {
        val added = shelf.merge(tracks)
        if (added == 0) appText(R.string.ui_library_imports_already_in_my_music) else appText(R.string.ui_added) + trackCountText(added)
    }

    fun importFile(uri: Uri) = run { save(client.playlist(app, uri)) }

    fun addUrl(raw: String, title: String = "", linked: Boolean = false) = run {
        val manifest = playlistLink(raw)
        if (manifest != null && linked) {
            val source = PlaylistFeed.create(manifest)
            val current = shelf.linkedFeed(source.key)
            val incoming = client.playlist(source.address)
            if (current != null) {
                shelf.view(current.id)
                preview(current, source, incoming)
            } else {
                shelf.attachFeed(source, title, incoming)
                appText(R.string.ui_playlist_connected) + summary(incoming, incoming.entries.size)
            }
        } else if (manifest != null) {
            save(client.playlist(manifest))
        } else {
            val url = requireNotNull(audioLink(raw)) { appText(R.string.ui_enter_a_direct_https_link_to_an) }
            save(ImportedStreams(listOf(StreamEntry.create(url, title)), 0, 0), playlist = false)
        }
    }

    fun review(playlist: UserPlaylist) = run {
        val source = shelf.feed(playlist)
        preview(playlist, source, client.playlist(source.address))
    }

    private suspend fun preview(
        current: UserPlaylist, source: PlaylistFeed, incoming: ImportedStreams
    ): String? {
        val result = withContext(Dispatchers.Default) { PlaylistChange(current, source.address.host, incoming) }
        check(result.available(shelf.book)) { appText(R.string.ui_the_playlist_has_changed_check_for_updates) }
        if (!result.changed) return appText(R.string.ui_the_playlist_is_up_to_date)
        change = result
        return null
    }

    fun dismissReview() { change = null }

    fun update(exact: Boolean) {
        val update = change ?: return
        if (working) return
        change = null
        run {
            shelf.refreshFeed(update, exact)
            null
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun save(group: ImportedStreams, playlist: Boolean = true): String {
        val count = shelf.saveStreams(group.entries, playlist)
        return if (count == 0) appText(R.string.ui_library_imports_already_in_my_music) else appText(R.string.ui_added) + summary(group, count)
    }

    private fun summary(group: ImportedStreams, count: Int) = buildString {
        append(trackCountText(count))
        if (group.skipped > 0) append(appText(R.string.ui_skipped, group.skipped))
        if (group.duplicates > 0) append(appText(R.string.ui_duplicates, group.duplicates))
    }

    private fun run(action: suspend () -> String?) {
        if (working) return
        working = true
        notice = null
        job = scope.launch {
            try {
                notice = action()
            } catch (e: CancellationException) {
                notice = appText(R.string.ui_import_canceled)
                throw e
            } catch (e: Exception) {
                notice = catalogError(e)
            } finally {
                working = false
            }
        }
    }
}
