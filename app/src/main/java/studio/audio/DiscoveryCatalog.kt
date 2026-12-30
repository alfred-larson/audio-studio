package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

/** Only public search metadata. A page is never a temporary playback URL. */
@ConsistentCopyVisibility
data class CatalogOrigin internal constructor(val key: String, val page: String, val bandId: Long? = null) {
    internal val site: SearchSite?
        get() = when (key.substringBefore('/')) {
            SearchSite.SOUNDCLOUD.name -> SearchSite.SOUNDCLOUD
            SearchSite.BANDCAMP.name -> SearchSite.BANDCAMP
            else -> null
        }

    internal fun listing(
        title: String, artist: String, seconds: Int, artwork: String? = null, detail: String = ""
    ): SiteTrack? {
        val provider = site ?: return null
        val id = key.substringAfter('/').toLongOrNull() ?: return null
        if (id <= 0 || key != "${provider.name}/$id" || page.length !in 1..960) return null
        val sound = provider == SearchSite.SOUNDCLOUD
        if (!sound && (bandId ?: 0) <= 0) return null
        val url = page.publicUrl(if (sound) "soundcloud.com" else "bandcamp.com", track = true) ?: return null
        val cover = artwork?.takeIf { it.length <= 640 }?.publicUrl(if (sound) "sndcdn.com" else "bcbits.com")
        return SiteTrack(provider, id, title, artist, url, cover, detail.take(300), seconds, bandId)
    }

    internal fun record(): JSONArray = JSONArray().put(key).put(page).put(bandId ?: 0L)
}

internal fun JSONArray?.catalogOrigin(): CatalogOrigin? {
    if (this == null || length() != 3) return null
    val origin = CatalogOrigin(optString(0, ""), optString(1, ""), optLong(2, 0).takeIf { it > 0 })
    return origin.listing("", "", 0)?.origin()
}

internal fun SiteTrack.origin() = CatalogOrigin(key, page, bandId)

internal fun TasteSeed.forCatalog(site: SearchSite): TasteSeed {
    if (origin?.site != site) return this
    val track = origin.listing(song.title, song.artist, song.seconds) ?: return this
    return copy(song = song.copy(id = track.key, listing = track))
}

internal fun SiteTrack.recommendation(): TasteSong {
    val clean = catalogSong(artist, title, duration, key, site == SearchSite.BANDCAMP)
    return clean.copy(listing = copy(title = clean.title, artist = clean.artist))
}

internal fun TasteSong.online(): OnlineTrack {
    require(resolved)
    return listing ?: YoutubeTrack(id, title, artist, seconds, "https://i.ytimg.com/vi/$id/mqdefault.jpg")
}

/**
 * Related lists sometimes interleave completely new uploads with a stable core.
 * Don't treat their high position as proof of similarity. Keep them available
 * when there is independent evidence, including another seed or a known artist.
 * View counts have no effect on ordinary search, older songs or small catalogues.
 */
internal fun soundCloudRelated(response: JSONObject, now: Long): List<SiteTrack> {
    val songs = soundCloudPage(response, 0).tracks
    if (songs.size < 4) return songs
    val entries = response.getJSONArray("entries")
    val rows = (0 until minOf(36, entries.length())).mapNotNull { entries.optJSONObject(it) }
        .associateBy { it.optLong("id") }
    val views = songs.mapNotNull { rows[it.id]?.optLong("view_count", -1)?.takeIf { n -> n >= 0 } }.sorted()
    if (views.size < 4) return songs
    val median = views[views.size / 2]
    val fresh = songs.filter { song ->
        val date = rows[song.id]?.optLong("timestamp") ?: 0L
        date > 0 && now / 1000 - date in 0 until 30L * 86400
    }.mapTo(hashSetOf()) { it.id }
    // A very small list with just one or two established matches is especially noisy.
    val sparse = songs.size <= 12 && fresh.size * 2 >= songs.size && songs.size - fresh.size >= 2
    return songs.map { song ->
        val plays = rows[song.id]?.optLong("view_count", -1) ?: -1
        val isolated = plays in 0..1999 && plays * 50 < median
        if (song.id in fresh && (sparse || isolated)) song.copy(needsSupport = true) else song
    }
}

private val otherVersion = Regex(
    """(?:^|[^\p{L}\p{N}])(?:remix|bootleg|edit|flip|refix|rework|cover|sped[ -]?up|slowed|nightcore|8d|mashup|instrumental|karaoke|remake|кавер|ремикс|ускоренн\p{L}*|замедленн\p{L}*)(?:[^\p{L}\p{N}]|$)""",
    RegexOption.IGNORE_CASE
)

internal fun matchListing(seed: TasteSong, site: SearchSite, rows: List<SiteTrack>): SiteTrack? {
    val options = rows.filter { it.site == site }.mapNotNull { track ->
        val song = track.recommendation()
        if (otherVersion.containsMatchIn(track.title) && song.work != seed.work) return@mapNotNull null
        val direct = tasteKey(track.artist) == seed.author
        if (track.previewOnly && (!direct || song.work != seed.work)) return@mapNotNull null
        val candidate = if (track.previewOnly && song.seconds <= 31) song.copy(seconds = 0) else song
        direct to candidate
    }
    // Artist uploads outrank reuploads that happen to name the artist in the title.
    return (matchingRecording(seed, options.filter { it.first }.map { it.second })
        ?: matchingRecording(seed, options.filterNot { it.first }.map { it.second }))?.listing
}

private val cloudStatus = Regex("""(?i)\bHTTP(?:/\d(?:\.\d)?)? (?:Error )?([45]\d\d)\b""")
private val cloudNetworkFailure = Regex(
    """(?i)timed? out|timeout|connection (?:reset|refused|aborted)|remote end closed|temporary failure|network is unreachable|unexpected eof|broken pipe"""
)

/** One cancellable retry for a public catalogue read. A refusal, an empty
 * result or a superseded query must not start another extractor process. */
internal suspend fun <T : Any> soundCloudRequest(
    timeoutMs: Long = 24_000L,
    retryMs: Long = minOf(timeoutMs, 18_000L),
    onRetry: suspend () -> Unit = {},
    request: suspend () -> T
): T {
    suspend fun once(limit: Long): T = withTimeoutOrNull(limit) { request() }
        ?: throw SocketTimeoutException("SoundCloud")
    fun classify(error: Exception): Exception {
        if (error is CancellationException || error is DiscoveryHttpError) return error
        val text = error.message.orEmpty()
        val code = cloudStatus.find(text)?.groupValues?.get(1)?.toInt()
        if (code != null) return DiscoveryHttpError(code)
        if (error !is IOException && cloudNetworkFailure.containsMatchIn(text)) {
            return IOException("SoundCloud network error")
        }
        return error
    }
    try {
        return once(minOf(timeoutMs, 24_000L))
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        val error = classify(failure)
        val retry = when (error) {
            is DiscoveryHttpError -> error.retrySeconds == null && error.code in listOf(408, 500, 502, 503, 504)
            is SSLHandshakeException -> false
            else -> error is IOException
        }
        if (!retry) throw error
    }
    onRetry()
    delay(650L)
    return try {
        once(retryMs)
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        throw classify(failure)
    }
}

/** Both phases share one extractor process each. Key responses by their request,
 * so a missing result can never shift the remaining artists by one position. */
internal class SoundCloudRadio(
    private val now: Long,
    private val search: suspend (List<String>) -> Map<String, List<SiteTrack>>,
    private val related: suspend (List<Long>) -> Map<Long, List<SiteTrack>>,
    private val onRetry: suspend () -> Unit = {}
) : RadioBatch {
    override suspend fun loadAll(seeds: List<TasteSong>): List<TasteRadio?> {
        val site = SearchSite.SOUNDCLOUD
        val queries = seeds.filter { it.listing?.site != site && it.canQuery }.map { it.query }.distinct()
        // Keep this pair's resolved IDs while retrying the related list.
        // Concurrent pairs never share mutable state or repeat a completed lookup.
        var matches: List<SiteTrack?>? = null
        // A cold retry may still need both a search and the related list.
        return soundCloudRequest(retryMs = 32_000L, onRetry = onRetry) {
            val hits = matches ?: run {
                val pages = if (queries.isEmpty()) emptyMap() else search(queries)
                seeds.map { seed ->
                    seed.listing?.takeIf { it.site == site }
                        ?: pages[seed.query]?.let { matchListing(seed, site, it) }
                }.also { matches = it }
            }
            val ids = hits.mapNotNull { it?.id }.distinct()
            val responses = if (ids.isEmpty()) emptyMap() else related(ids)
            seeds.mapIndexed { i, seed ->
                val hit = hits[i] ?: return@mapIndexed null
                val tracks = responses.getValue(hit.id).asSequence()
                    .filter { it.site == site && it.id != hit.id && !it.previewOnly }
                    .map { it.recommendation() }.filter { it.asCandidate }.distinctBy { it.key }.take(36).toList()
                if (tracks.isEmpty()) return@mapIndexed null
                val seconds = if (hit.previewOnly && hit.duration <= 31) seed.seconds else hit.duration
                TasteRadio(seed.copy(id = hit.key, seconds = seconds, listing = hit), tracks, now)
            }
        }
    }
}
