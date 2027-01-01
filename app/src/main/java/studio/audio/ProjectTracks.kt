package studio.audio

import kotlin.math.roundToInt

internal const val PROJECT_REF = "studio:project/"
internal val projectIdPattern = Regex("""[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}""")

/** Never resolve a library string as a path. Only an ID from the local project
 * index can supply a file. The same saved edit may belong to several lists. */
internal val LibraryTrack.projectKey: String?
    get() = if (!uri.startsWith(PROJECT_REF)) null else
        uri.substring(PROJECT_REF.length).takeIf(projectIdPattern::matches)

internal val StudioProject.libraryUri get() = PROJECT_REF + id
internal val StudioProject.artCacheKey get() = "$libraryUri#$modified"

internal val StudioProject.listeningFrames: Long
    get() = with(session) {
        val clip = TrimSelection(this@listeningFrames.frames, start, end, removeInside).duration
        if (bypass) clip else params.outputFrames(clip) + if (keepTail) effectTail(params) else 0L
    }

internal fun StudioProject.song(): LibraryTrack {
    require(projectIdPattern.matches(id))
    return LibraryTrack(
        uri = libraryUri, name = title, folder = localText("Проекты", "Projects", "Проєкти"),
        artist = session.tags?.artist.orEmpty(), album = session.tags?.album.orEmpty(),
        seconds = (listeningFrames.toDouble() / SAMPLE_RATE).roundToInt().coerceAtLeast(1)
    )
}

/** Opening the editor resumes a saved cursor. Listening starts at the left
 * edge, and repeat is owned by the queue even if the editor had a single loop. */
internal fun StudioProject.playback(decodedFrames: Long, queueMode: RepeatMode?): SavedSession {
    // A decoder upgrade can change padding. Keep cuts in source time and
    // extend an untrimmed end to cover the full decoded source.
    val saved = if (decodedFrames == frames) session else decodeSession(
        encodeSession(session.copy(end = if (session.end == frames && session.start != session.end)
            decodedFrames else session.end)),
        decodedFrames
    )
    return if (queueMode == null) saved else saved.copy(cursor = if (saved.removeInside) 0L else saved.start,
        repeat = queueMode, track = libraryUri)
}

/** Reconcile linked entries after a save, or after a restart between a
 * manifest commit and a library write. A damaged index cannot prove deletion. */
internal fun MusicBook.refreshProjects(index: ProjectIndex, deleted: String? = null): MusicBook {
    if (tracks.none { it.uri.startsWith(PROJECT_REF) } && preview.none { it.uri.startsWith(PROJECT_REF) }) return this
    val known = index.projects.associateBy { it.libraryUri }
    val removed = hashSetOf<String>()
    fun updated(list: List<LibraryTrack>): List<LibraryTrack> {
        var changed = false
        val copy = list.mapNotNull { track ->
            val uri = track.uri
            if (!uri.startsWith(PROJECT_REF)) return@mapNotNull track
            val replacement = known[uri]?.song()
            when {
                replacement != null && replacement == track -> track
                replacement != null -> replacement.also { changed = true }
                index.broken > 0 && uri != deleted -> track
                else -> { changed = true; removed.add(uri); null }
            }
        }
        return if (changed) copy else list
    }
    val items = updated(tracks)
    val temporary = updated(preview)
    if (items === tracks && temporary === preview) return this
    if (removed.isEmpty()) return copy(tracks = items, preview = temporary)
    return copy(
        tracks = items, preview = temporary,
        likes = likes - removed,
        lists = lists.map { it.copy(ids = it.ids - removed) },
        queue = queue.copy(order = queue.order - removed, extras = queue.extras - removed)
    )
}
