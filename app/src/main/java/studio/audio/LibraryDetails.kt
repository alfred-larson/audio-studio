package studio.audio

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/** Keep the source filename and explicit playlist label. Fill missing tags
 * only from metadata of the recording the user already opened. */
internal class ReadTags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val number: String?,
    val frames: Long
) {
    private fun String?.clean() = this?.trim()?.takeUnless {
        it.equals("<unknown>", true) || it.contains("://") || it.contains('\u0000')
    }?.mediaLabel(180).orEmpty()

    fun applyTo(item: LibraryTrack): LibraryTrack {
        if (item.uri.startsWith(PROJECT_REF)) return item
        val embedded = if (item.remote || item.uri.startsWith("content://media/") ||
            item.tagTitle.isNotBlank()) item.tagTitle else title.clean()
        val position = number?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it in 1..99_999 }
        val update = item.copy(
            tagTitle = embedded.takeUnless { it.equals(item.name.withoutAudioExtension(), true) }.orEmpty(),
            artist = item.artist.ifBlank { artist.clean() },
            album = item.album.ifBlank { album.clean() },
            seconds = if (item.seconds > 0) item.seconds else
                (frames.toDouble() / SAMPLE_RATE).roundToInt().coerceAtLeast(0),
            number = if (item.number > 0) item.number else position ?: 0
        )
        return if (update == item) item else update
    }
}

internal fun MusicBook.withTags(id: String, tags: ReadTags): MusicBook {
    val old = byId[id] ?: return this
    val known = tags.applyTo(old)
    if (known === old) return this
    fun update(items: List<LibraryTrack>): List<LibraryTrack> {
        val i = items.indexOfFirst { it.uri == id }
        if (i < 0) return items
        return items.toMutableList().also { it[i] = known }
    }
    return copy(tracks = update(tracks), preview = update(preview))
}

internal enum class TrackSection { INFO, ARTIST, ALBUM }

// Keep punctuation and digits when grouping: artists such as "A+" and
// "A" must not end up on a single page through typo/layout corrections.
private val groupSpaces = Regex("\\s+")
internal fun String.groupKey() = Normalizer.normalize(trim(), Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).replace(groupSpaces, " ")

internal fun LibraryTrack.origin() = when {
    uri.startsWith(ARCHIVE_REF) -> "Internet Archive"
    uri.startsWith(DAV_REF) -> "WebDAV"
    uri.startsWith(JELLY_REF) -> "Jellyfin"
    uri.startsWith(SERVER_REF) -> localText("Мой сервер", "My server", "Мій сервер")
    uri.startsWith(LINK_REF) -> "HTTPS"
    uri.startsWith(PROJECT_REF) -> localText("Мои проекты", "My projects", "Мої проєкти")
    shared -> localText("Из другого приложения", "From another app", "З іншого застосунку")
    uri.isBlank() -> ""
    else -> localText("На устройстве", "On device", "На пристрої")
}

/** A release on Internet Archive can be a compilation. For files without
 * an artist, keep distinct folders separate even if album titles agree. */
internal fun LibraryTrack.albumKey(): String {
    if (uri.startsWith(ARCHIVE_REF)) return "archive:" + uri.substringAfter(ARCHIVE_REF).substringBefore('/')
    val by = artist.groupKey()
    val key = album.groupKey()
    return if (by.isNotEmpty()) "by:$by\u0000$key"
    else "folder:$remote:$folder\u0000$key"
}

internal fun List<LibraryTrack>.inTrackOrder() = sortedBy { if (it.number > 0) it.number else Int.MAX_VALUE }

internal fun tracksFrom(
    reference: LibraryTrack,
    section: TrackSection,
    library: List<LibraryTrack>,
    queue: List<LibraryTrack>,
    checkpoint: () -> Unit = {}
): List<LibraryTrack> {
    val artist = reference.artist.groupKey()
    val album = reference.album.groupKey()
    if (section == TrackSection.INFO || section == TrackSection.ALBUM && album.isBlank() ||
        section == TrackSection.ARTIST && artist.isBlank()) return emptyList()
    val key = reference.albumKey()
    val hits = linkedMapOf<String, LibraryTrack>()
    var index = 0
    fun visit(list: List<LibraryTrack>) {
        for (song in list) {
            if (++index % 96 == 0) checkpoint()
            if (song.uri.isBlank() || song.uri in hits) continue
            val match = if (section == TrackSection.ARTIST) song.artist.groupKey() == artist
                else song.albumKey() == key
            if (match) hits[song.uri] = song
        }
    }
    visit(library)
    visit(queue)
    visit(listOf(reference))
    checkpoint()
    val entries = hits.values.toList()
    return if (section == TrackSection.ALBUM) entries.inTrackOrder()
        else entries
}
