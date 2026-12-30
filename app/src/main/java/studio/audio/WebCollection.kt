package studio.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One explicit tap grants one batch of read-only Depth: 1 requests. */
internal const val WEB_BATCH = 12
internal const val WEB_FOLDER_LIMIT = 512
internal const val WEB_TRACK_LIMIT = 12_000
private const val WEB_LABEL_LIMIT = 4_000_000

/** An inaccessible/missing child may be skipped. Authentication, rate and
 * connectivity errors must halt the whole batch and allow manual retry. */
internal class WebFolderUnavailable(message: String) : IllegalStateException(message)

/** Ephemeral snapshot of the currently chosen folder. Every child path has
 * exactly one parent, so per-page deduplication is enough to prevent cycles. */
internal class WebCollection private constructor(
    val path: List<String>,
    private val pending: List<List<String>>,
    val tracks: List<LibraryTrack>,
    val visited: Int,
    val skipped: Int,
    val limited: Boolean,
    private val characters: Int
) {
    val hasMore get() = pending.isNotEmpty()
    val page = WebPage(path, emptyList(), tracks)

    companion object {
        fun start(root: WebPage) = WebCollection(
            root.path, emptyList(), emptyList(), 0, 0, false, 0
        ).extend(root, root.path, initial = true)
    }

    private fun extend(page: WebPage?, target: List<String>, initial: Boolean = false): WebCollection {
        val folders = if (initial) mutableListOf() else pending.drop(1).toMutableList()
        val read = if (initial) 0 else visited + 1
        var full = limited
        val merged = ArrayList(tracks)
        var used = characters
        if (page != null) {
            require(page.path == target)
            val added = hashSetOf<String>()
            for (folder in page.folders) {
                val segment = folder.segment
                if (segment.isBlank() || segment.startsWith('.') || '/' in segment || '\\' in segment ||
                    segment.length > 768 || segment.any(Char::isISOControl) || !added.add(segment)) continue
                if (read + folders.size >= WEB_FOLDER_LIMIT || target.size >= 95) {
                    full = true
                    break
                }
                folders.add(target + segment)
            }
            // WebFolders.page already validated each path against the exact
            // server and parent. Still deduplicate opaque IDs when combining.
            val ids = tracks.mapTo(hashSetOf()) { it.uri }
            for (track in page.tracks) {
                if (!track.uri.startsWith(DAV_REF) || !ids.add(track.uri)) continue
                val count = track.uri.length + track.name.length + track.album.length + track.folder.length
                if (merged.size >= WEB_TRACK_LIMIT || used + count > WEB_LABEL_LIMIT) {
                    full = true
                    folders.clear()
                    break
                }
                used += count
                merged.add(track)
            }
        }
        if (merged.size >= WEB_TRACK_LIMIT && folders.isNotEmpty()) {
            full = true
            folders.clear()
        }
        return WebCollection(path, folders, merged, read, skipped + if (page == null) 1 else 0, full, used)
    }

    /** Publish each complete page, never the incomplete one. Interrupted
     * transfers can therefore continue from precisely the pending folder. */
    suspend fun more(
        request: suspend (List<String>) -> WebPage,
        progress: suspend (WebCollection) -> Unit
    ) {
        var index = this
        val context = currentCoroutineContext()
        repeat(WEB_BATCH) {
            context.ensureActive()
            val next = index.pending.firstOrNull() ?: return
            val result = try { request(next) } catch (_: WebFolderUnavailable) { null }
            context.ensureActive()
            index = index.extend(result, next)
            context.ensureActive()
            progress(index)
        }
    }
}
