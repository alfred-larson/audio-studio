package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

internal fun trackCountText(count: Int) = countText(count, localText("трек", "track", "трек"), localText("трека", "tracks", "треки"), localText("треков", "tracks", "треків"))

internal fun countText(count: Int, single: String, few: String, many: String): String {
    val noun = when {
        StudioLanguage.current == StudioLanguage.EN -> if (count == 1) single else many
        count % 100 in 11..14 -> many
        count % 10 == 1 -> single
        count % 10 in 2..4 -> few
        else -> many
    }
    return "$count $noun"
}

private val nonWords = Regex("[^\\p{L}\\p{N}]+")
private val marks = Regex("\\p{Mn}+")
private val spaces = Regex("\\s+")
private val unsafeName = Regex("[\\p{Cc}\\p{Cf}/\\\\?*:|\\\"<>]+")
private val address = Regex("(?i)https?://\\S+")

internal fun searchKey(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT).replace('ё', 'е'), Normalizer.Form.NFD)
        .replace(marks, "").replace(nonWords, " ").trim()

internal fun String.mediaLabel(limit: Int = 180): String =
    take(2048).replace(address, "").replace(unsafeName, " ").replace(spaces, " ").trim().take(limit).trim()

internal fun String.withoutAudioExtension(): String {
    val ext = substringAfterLast('.', "")
    return if (ext.lowercase(Locale.ROOT) in audioExtensions) substringBeforeLast(".") else this
}

internal fun durationLabel(seconds: Int): String {
    if (seconds < 1) return ""
    val minutes = seconds / 60
    val s = (seconds % 60).toString().padStart(2, '0')
    if (minutes < 60) return "$minutes:$s"
    return "${minutes / 60}:" + (minutes % 60).toString().padStart(2, '0') + ":$s"
}

// online is retained for compatibility with local files saved by the old
// YouTube importer. Only a source reference actually needs the network.
data class LibraryTrack(
    val uri: String,
    val name: String,
    val folder: String = "",
    val online: Boolean = false,
    val artist: String = "",
    val album: String = "",
    val seconds: Int = 0,
    val credit: String = "",
    val shared: Boolean = false,
    val tagTitle: String = "",
    val number: Int = 0,
    val catalogOrigin: CatalogOrigin? = null
) {
    val remote get() = uri.startsWith(ARCHIVE_REF) || uri.startsWith(LINK_REF) || uri.startsWith(SERVER_REF) || uri.startsWith(DAV_REF)
    internal val cacheKey by lazy(LazyThreadSafetyMode.PUBLICATION) { offlineKey(uri) }
    val title get() = if (uri.startsWith(PROJECT_REF)) name else
        tagTitle.ifBlank { name.withoutAudioExtension().ifBlank { name } }
    val subtitle get() = artist.ifBlank { album.ifBlank { folder } }
    internal val description: String
        get() {
            if (uri.startsWith(PROJECT_REF)) return listOf(localText("Проект", "Project", "Проєкт"), artist)
                .filter { it.isNotBlank() }.joinToString(" · ")
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val format = if (ext in audioExtensions && ext != "audio") ext.uppercase(Locale.ROOT) else ""
            return listOf(subtitle, format).filter { it.isNotBlank() }.joinToString(" · ")
        }
    internal val detail: String
        get() {
            val info = description
            val time = durationLabel(seconds)
            return when {
                time.isEmpty() -> info
                info.isEmpty() -> time
                else -> "$info · $time"
            }
        }
    internal val searchFields by lazy(LazyThreadSafetyMode.PUBLICATION) { SearchFields(this) }
}

internal const val ARCHIVE_REF = "studio:archive/"
internal const val LINK_REF = "studio:link/"
internal const val DAV_REF = "studio:dav/"
internal const val SERVER_REF = "studio:server/"

internal fun encodeTracks(tracks: List<LibraryTrack>): String = JSONArray().apply {
    for (track in tracks) put(JSONObject().apply {
        put("uri", track.uri)
        put("name", track.name)
        put("folder", track.folder)
        put("online", track.online)
        if (track.artist.isNotBlank()) put("artist", track.artist)
        if (track.album.isNotBlank()) put("album", track.album)
        if (track.seconds > 0) put("seconds", track.seconds)
        if (track.credit.isNotBlank()) put("credit", track.credit)
        if (track.shared) put("shared", true)
        if (track.tagTitle.isNotBlank()) put("tagTitle", track.tagTitle)
        if (track.number > 0) put("number", track.number)
        if (track.online) track.catalogOrigin?.let { put("catalog", it.record()) }
    })
}.toString()

internal fun decodeTracks(text: String): List<LibraryTrack> {
    val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
    val seen = hashSetOf<String>()
    return buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val uri = item.optString("uri")
            val name = item.optString("name")
            if (name.isBlank() || uri.isBlank() || !seen.add(uri)) continue
            add(LibraryTrack(uri, name, item.optString("folder"), item.optBoolean("online", false),
                item.optString("artist"), item.optString("album"), item.optInt("seconds", 0).coerceAtLeast(0),
                item.optString("credit"), item.optBoolean("shared", false), item.optString("tagTitle"),
                item.optInt("number", 0).coerceIn(0, 99_999), item.optJSONArray("catalog").catalogOrigin()))
        }
    }
}
