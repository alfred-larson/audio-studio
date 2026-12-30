package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

internal data class YoutubeTrack(
    val id: String,
    override val title: String,
    override val artist: String,
    override val duration: Int,
    override val thumbnail: String?,
    override val page: String = "https://www.youtube.com/watch?v=$id",
    val published: String? = null
) : OnlineTrack {
    override val site get() = SearchSite.YOUTUBE
    override val key get() = id
}

internal sealed interface YoutubePageKey {
    data class Videos(val offset: Int) : YoutubePageKey
    data class Songs(val token: String) : YoutubePageKey
}

internal data class YoutubePage(
    val tracks: List<YoutubeTrack>, val next: YoutubePageKey?, val music: Boolean = false
)

private const val SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
private const val ITEM = "musicResponsiveListItemRenderer(playlistItemData/videoId," +
    "navigationEndpoint/watchEndpoint/videoId,flexColumns/musicResponsiveListItemFlexColumnRenderer/text/runs/text," +
    "thumbnail/musicThumbnailRenderer/thumbnail/thumbnails(url,width))"
private const val SHELF = "(continuations/nextContinuationData/continuation,contents/$ITEM)"
private const val RESULTS = "contents/tabbedSearchResultsRenderer/tabs/tabRenderer/content/" +
    "sectionListRenderer/contents/musicShelfRenderer$SHELF"
private const val MORE = "continuationContents/musicShelfContinuation$SHELF"

/** Use a single flat search. Query the song index only after a genuinely empty
 * first page. Errors, restrictions and cancellation must reach the caller. */
internal suspend fun YoutubeMusicMetadata.searchCatalog(
    query: String, key: YoutubePageKey?, flat: suspend (Int) -> YoutubePage
): YoutubePage = when (key) {
    is YoutubePageKey.Songs -> searchSongs(query, key.token)
    is YoutubePageKey.Videos -> flat(key.offset)
    null -> {
        val page = flat(0)
        if (page.tracks.isEmpty()) searchSongs(query) else page
    }
}

/** Some names produce no public video results even when the music catalog has the artist. */
internal suspend fun YoutubeMusicMetadata.searchSongs(query: String, token: String? = null): YoutubePage {
    require(query.isNotBlank() && query.length <= 180 && !query.any(Char::isISOControl))
    val request = JSONObject()
    if (token == null) request.put("query", query).put("params", SONGS)
    else require(validContinuation(token))
    val data = call("search", request, if (token == null) RESULTS else MORE, token)
    if (!data.has(if (token == null) "contents" else "continuationContents")) {
        throw IOException(localText("Нет данных поиска YouTube Music", "No YouTube Music search data", "Немає даних пошуку YouTube Music"))
    }
    return songPage(data, query, token)
}

private fun validContinuation(value: String) =
    value.length in 1..8192 && value.all { it.isLetterOrDigit() || it in "_-%+./=" }

private fun JSONObject.label(field: String): String =
    if (isNull(field)) "" else optString(field, "").trim()

private fun JSONArray?.cover(): String? {
    var closest: String? = null
    var distance = Int.MAX_VALUE
    objects { item ->
        val url = item.label("url").toHttpUrlOrNull() ?: return@objects
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            !(url.host.endsWith(".ytimg.com") || url.host.endsWith(".googleusercontent.com") ||
                url.host.endsWith(".ggpht.com"))) return@objects
        val delta = abs(item.optInt("width", 0).coerceIn(0, 10000) - 240)
        if (delta < distance) {
            distance = delta
            closest = url.toString()
        }
    }
    return closest
}

private fun JSONObject.song(): YoutubeTrack? {
    val id = obj("playlistItemData")?.label("videoId").orEmpty().ifEmpty {
        obj("navigationEndpoint", "watchEndpoint")?.label("videoId").orEmpty()
    }
    if (!id.matches(discoveryVideoId)) return null
    val columns = optJSONArray("flexColumns") ?: return null
    fun runs(i: Int) = columns.optJSONObject(i)
        .obj("musicResponsiveListItemFlexColumnRenderer", "text")?.optJSONArray("runs")
    val title = buildString { runs(0).objects { append(it.optString("text", "")) } }.trim()
    if (title.isBlank()) return null
    // Keep punctuation-only titles and collaborative credits exactly as published.
    val artist = buildString { runs(1).objects { append(it.optString("text", "")) } }
        .substringBefore('•').trim().ifBlank { "YouTube Music" }
    var duration = 0
    for (i in 1 until columns.length()) runs(i).objects {
        val seconds = clockValue(it.label("text"))
        if (seconds > 0) duration = seconds
    }
    val cover = obj("thumbnail", "musicThumbnailRenderer", "thumbnail")?.optJSONArray("thumbnails").cover()
    return YoutubeTrack(id, title, artist, duration, cover)
}

internal fun songPage(data: JSONObject, query: String, previous: String? = null): YoutubePage {
    var next: String? = null
    val tracks = arrayListOf<YoutubeTrack>()
    fun append(shelf: JSONObject?) {
        if (shelf == null) return
        shelf.optJSONArray("contents").objects { row ->
            row.optJSONObject("musicResponsiveListItemRenderer")?.song()?.let(tracks::add)
        }
        shelf.optJSONArray("continuations").objects { page ->
            val value = page.optJSONObject("nextContinuationData")?.label("continuation").orEmpty()
            if (value != previous && validContinuation(value)) next = value
        }
    }
    if (previous != null) {
        append(data.obj("continuationContents", "musicShelfContinuation"))
    } else {
        data.obj("contents", "tabbedSearchResultsRenderer")?.optJSONArray("tabs").objects { tab ->
            tab.obj("tabRenderer", "content", "sectionListRenderer")?.optJSONArray("contents").objects {
                append(it.optJSONObject("musicShelfRenderer"))
            }
        }
    }
    val key = tasteKey(query)
    val unique = tracks.distinctBy { it.id }
    val ranked = if (key.isEmpty() || previous != null) unique else unique.sortedByDescending {
        key == tasteKey(it.artist + it.title) || key == tasteKey(it.title + it.artist)
    }
    return YoutubePage(ranked, next?.takeIf { ranked.isNotEmpty() }?.let(YoutubePageKey::Songs), music = true)
}

internal fun videoPage(data: JSONObject, offset: Int, limit: Int): YoutubePage {
    val entries = data.getJSONArray("entries")
    val tracks = buildList {
        entries.objects { item ->
            val id = item.label("id")
            if (id.matches(discoveryVideoId)) {
                val artist = item.label("channel").ifBlank { item.label("uploader") }.ifBlank { "YouTube" }
                add(YoutubeTrack(
                    id, item.label("title").ifBlank { localText("Без названия", "Untitled", "Без назви") }, artist,
                    item.optInt("duration", 0), item.optJSONArray("thumbnails").cover(),
                    published = youtubeUploadDate(item.label("upload_date"))
                ))
            }
        }
    }.distinctBy { it.id }
    // Flat playlists can include deleted videos. Advance by the raw entry count.
    val next = if (entries.length() == limit) YoutubePageKey.Videos(offset + limit) else null
    return YoutubePage(tracks, next)
}
