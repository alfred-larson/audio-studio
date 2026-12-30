package studio.audio

private val recordingFolder = Regex(
    """(?:^|/)(?:recordings?|recorders?|voice(?: notes?)?|audiomessages|whatsapp|telegram|ring(?:tones?)?|alarms|notifications|диктофон|записи)(?:[ /]|$)""",
    RegexOption.IGNORE_CASE
)

/** Read only music metadata the app can already see. Project titles, temporary
 * shares, private server paths and text entered in search are never inputs. */
internal fun discoveryLibrary(
    book: MusicBook,
    recent: ListeningHistory,
    device: List<DeviceSong>,
    checkpoint: () -> Unit = {}
): List<TasteSeed> {
    val played = if (recent.enabled) recent.ids.withIndex().associate { it.value to it.index } else emptyMap()
    val likes = book.liked
    val input = ArrayList<TasteInput>()
    fun add(track: LibraryTrack, originalName: String = "") {
        if (track.shared || track.remote || track.projectKey != null ||
            recordingFolder.containsMatchIn(track.folder)) return
        if (!track.onDevice(emptySet()) &&
            !track.uri.startsWith("content://com.android.providers.downloads.documents/")) return
        val fromName = track.artist.isBlank() && originalName.isNotBlank() &&
            (originalName.contains(" - ") || originalName.contains("_-_") ||
                originalName.contains(" — ") || originalName.contains(" – "))
        input += TasteInput(
            if (fromName) originalName else track.name, track.artist,
            if (fromName) "" else track.tagTitle, track.seconds,
            liked = track.uri in likes, recent = played[track.uri] ?: -1,
            origin = track.catalogOrigin?.takeIf { track.online }
        )
    }
    for ((i, track) in book.tracks.withIndex()) {
        if (i % 128 == 0) checkpoint()
        add(track)
    }
    for ((i, song) in device.withIndex()) {
        if (i % 128 == 0) checkpoint()
        if (song.music) add(song.track, song.filename)
    }
    return tasteInputs(input, checkpoint)
}
