package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal const val SOUNDCLOUD_PAGE_SIZE = 20

internal enum class SearchSite(val label: String, val preference: String) {
    YOUTUBE("YouTube", "search_youtube"),
    SOUNDCLOUD("SoundCloud", "search_soundcloud"),
    BANDCAMP("Bandcamp", "search_bandcamp")
}

internal sealed interface OnlineTrack {
    val site: SearchSite
    val key: String
    val title: String
    val artist: String
    val page: String
    val duration: Int
    val thumbnail: String?
}

internal data class SiteTrack(
    override val site: SearchSite, val id: Long, override val title: String, override val artist: String,
    override val page: String, val artwork: String?, val detail: String,
    override val duration: Int = 0, val bandId: Long? = null,
    val previewOnly: Boolean = false,
    val needsSupport: Boolean = false
) : OnlineTrack {
    override val key get() = "${site.name}/$id"
    override val thumbnail get() = artwork

    fun extractorSource(): String {
        require(id > 0)
        return when (site) {
            SearchSite.SOUNDCLOUD -> "https://api.soundcloud.com/tracks/$id"
            SearchSite.BANDCAMP -> {
                require(bandId != null && bandId > 0)
                "studio-bc:$bandId:$id"
            }
            SearchSite.YOUTUBE -> error("Use the YouTube video ID")
        }
    }
}

internal data class SitePage(val tracks: List<SiteTrack>, val nextOffset: Int? = null)

private fun JSONObject.caption(key: String) = (opt(key) as? String).orEmpty().trim()
    .take(300).replace('\n', ' ').replace('\r', ' ')

// Never forward service API URLs, tracking parameters or private sharing tokens to an intent.
internal fun String.publicUrl(domain: String, track: Boolean = false): String? {
    val url = toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (url.host != domain && !url.host.endsWith(".$domain")) return null
    if (track) {
        val parts = url.pathSegments
        if (parts.size != 2 || parts.any { it.isBlank() || '/' in it || it.any(Char::isISOControl) }) return null
        if (domain == "bandcamp.com" && parts.first() != "track") return null
        if (domain == "soundcloud.com" && url.host !in setOf(domain, "www.$domain")) return null
    }
    return url.newBuilder().query(null).fragment(null).build().toString()
}

private inline fun JSONArray.tracks(parse: (JSONObject, Long) -> SiteTrack?): List<SiteTrack> {
    val rows = buildList {
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            val id = row.optString("id").toLongOrNull()?.takeIf { it > 0 } ?: continue
            parse(row, id)?.let { add(it) }
        }
    }
    return rows.distinctBy { it.id }
}

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT).withZone(ZoneOffset.UTC)

internal fun soundCloudPage(response: JSONObject, offset: Int): SitePage {
    val entries = response.getJSONArray("entries")
    val rows = entries.tracks { row, id ->
        val title = row.caption("title").ifEmpty { return@tracks null }
        val url = row.optString("webpage_url").publicUrl("soundcloud.com", track = true) ?: return@tracks null
        val thumbnails = row.optJSONArray("thumbnails")
        val artwork = (0 until (thumbnails?.length() ?: 0)).reversed().firstNotNullOfOrNull {
            thumbnails?.optJSONObject(it)?.optString("url")?.publicUrl("sndcdn.com")
        }
        val seconds = row.optDouble("duration").takeIf { it.isFinite() && it >= 1 }?.roundToInt() ?: 0
        val length = seconds.takeIf { it > 0 }?.let(::durationLabel)
        val date = row.optLong("timestamp").takeIf { it in 1..253402300799L }
            ?.let { dateFormat.format(Instant.ofEpochSecond(it)) }
        SiteTrack(SearchSite.SOUNDCLOUD, id, title, row.caption("uploader").ifEmpty { row.caption("artist") },
            url, artwork, listOfNotNull(length, date).joinToString("  ·  "), duration = seconds,
            previewOnly = row.optBoolean("studio_preview"))
    }
    val next = if (entries.length() >= SOUNDCLOUD_PAGE_SIZE) offset + entries.length() else null
    return SitePage(rows, next)
}

internal fun bandcampPage(response: JSONObject): SitePage {
    val entries = response.getJSONObject("auto").getJSONArray("results")
    val tracks = entries.tracks { row, id ->
        if (row.optString("type") != "t") return@tracks null
        val title = row.caption("name").ifEmpty { return@tracks null }
        val url = row.optString("item_url_path").publicUrl("bandcamp.com", track = true) ?: return@tracks null
        // The search response can omit the album-art prefix in img and return
        // a 404. Album artwork uses a zero-padded ID and the 150 px size.
        val art = bandcampArtwork(row.optLong("art_id")) ?: row.optString("img").publicUrl("bcbits.com")
        val bandId = row.optString("band_id").toLongOrNull()?.takeIf { it > 0 } ?: return@tracks null
        SiteTrack(SearchSite.BANDCAMP, id, title, row.caption("band_name"), url, art,
            row.caption("album_name").takeUnless { it == title }.orEmpty(), bandId = bandId)
    }
    // full_page returns a single ranked batch. There is no continuation token.
    return SitePage(tracks)
}

internal fun bandcampArtwork(id: Long) = id.takeIf { it > 0 }?.let {
    "https://f4.bcbits.com/img/a${it.toString().padStart(10, '0')}_7.jpg"
}

internal object BandcampSearch {
    private val http by lazy { catalogHttp() }

    internal fun request(query: String): Request {
        val data = JSONObject().put("search_text", query).put("search_filter", "t")
            .put("full_page", true).put("fan_id", JSONObject.NULL)
        return Request.Builder().url("https://bandcamp.com/api/bcsearch_public_api/1/autocomplete_elastic")
            .header("Accept", "application/json")
            .post(data.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
    }

    suspend fun search(query: String) = bandcampPage(http.catalogJson(request(query)))
}
