package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class RelatedRelease(val band: Long, val album: Long, val featured: Long)
internal data class BandcampLinks(val seconds: Int, val albums: List<RelatedRelease>)

private val releaseCard = Regex("""(?i)<li\b[^>]{0,4096}>""")
private val releaseAttribute = Regex("""\b(data-(?:albumid|artistid|trackid|from)|class)\s*=\s*["']([^"']{0,180})["']""")

/** Read Bandcamp's own "if you like" cards, excluding news, featured and
 * editorial slots that can appear inside the very same list. Never follow
 * a URL in a card. Album metadata is resolved using the two numeric IDs. */
internal fun bandcampLinks(page: String, seed: SiteTrack): BandcampLinks {
    val begin = page.indexOf("data-tralbum=\"")
    if (begin < 0) throw IOException("Missing Bandcamp metadata")
    val start = begin + "data-tralbum=\"".length
    val end = page.indexOf('"', start)
    if (end < 0 || end - start > 512 * 1024) throw IOException("Invalid Bandcamp metadata")
    val data = JSONObject(page.substring(start, end).replace("&quot;", "\"").replace("&amp;", "&"))
    if (data.optLong("id") != seed.id || data.optString("item_type") != "track") {
        throw IOException("Bandcamp returned a different track")
    }
    val info = data.optJSONArray("trackinfo")?.optJSONObject(0)
    if (info == null || info.optLong("track_id") != seed.id) throw IOException("Missing track details")
    val seconds = info.optDouble("duration").takeIf { it.isFinite() && it in 1.0..86400.0 }?.roundToInt() ?: 0
    val section = page.indexOf("id=\"recommendations_container\"", end)
    if (section < 0) return BandcampLinks(seconds, emptyList())
    val cards = releaseCard.findAll(page.substring(section, minOf(page.length, section + 140_000)))
    val albums = cards.mapNotNull { card ->
        val attrs = releaseAttribute.findAll(card.value).associate { it.groupValues[1] to it.groupValues[2] }
        if ("recommended-album" !in attrs["class"].orEmpty().split(' ') ||
            attrs["data-from"]?.startsWith("footer-cc-") != true) return@mapNotNull null
        fun number(key: String) = attrs[key]?.toLongOrNull()?.takeIf { it > 0 }
        val band = number("data-artistid") ?: return@mapNotNull null
        val album = number("data-albumid") ?: return@mapNotNull null
        val featured = number("data-trackid") ?: return@mapNotNull null
        if (featured == seed.id || album == data.optJSONObject("current")?.optLong("album_id")) return@mapNotNull null
        RelatedRelease(band, album, featured)
    }.distinctBy { it.album }.take(4).toList()
    return BandcampLinks(seconds, albums)
}

internal fun bandcampSongs(album: RelatedRelease, json: JSONObject, near: Int): List<TasteSong> {
    if (json.optLong("id") != album.album || json.optString("type") != "a" ||
        json.optJSONObject("band")?.optLong("band_id") != album.band) return emptyList()
    val cover = bandcampArtwork(json.optLong("art_id"))
    val tracks = json.optJSONArray("tracks") ?: return emptyList()
    val songs = mutableListOf<TasteSong>()
    for (i in 0 until minOf(tracks.length(), 180)) {
        val track = tracks.optJSONObject(i) ?: continue
        if (!track.optBoolean("is_streamable") || track.optLong("band_id") != album.band ||
            track.optLong("album_id") != album.album ||
            !track.optJSONObject("streaming_url")?.optString("mp3-128", "").orEmpty().startsWith("https://")) continue
        val id = track.optLong("track_id").takeIf { it > 0 } ?: continue
        val page = track.optString("track_url").publicUrl("bandcamp.com", track = true) ?: continue
        val seconds = track.optDouble("duration").takeIf { it.isFinite() && it in 1.0..86400.0 }?.roundToInt() ?: continue
        val artist = track.optString("band_name", "").trim()
        val title = track.optString("title", "").trim()
        if (title.isBlank() || artist.isBlank()) continue
        val entry = SiteTrack(SearchSite.BANDCAMP, id, title, artist, page,
            bandcampArtwork(track.optLong("art_id")) ?: cover, durationLabel(seconds), seconds, album.band)
        val song = entry.recommendation()
        if (song.asCandidate) songs.add(song)
    }
    return songs.sortedWith(compareBy<TasteSong> { it.listing?.id != album.featured }
        .thenBy { if (near > 0) abs(near - it.seconds) else 0 })
        .distinctBy { it.key }.take(8)
}

private fun bandcampFailure(response: Response) =
    DiscoveryHttpError(response.code, response.header("Retry-After")?.toLongOrNull())

internal class BandcampRadio(private val http: OkHttpClient = catalogHttp(), background: Boolean = false) {
    private val slots = Semaphore(if (background) 1 else 2)
    private val albumLimit = if (background) 2 else 4

    private suspend fun resolve(seed: TasteSong): SiteTrack? {
        seed.listing?.takeIf { it.site == SearchSite.BANDCAMP }?.let { return it }
        if (!seed.canQuery) return null
        val result = slots.withPermit {
            http.catalogJson(BandcampSearch.request(seed.query), ::bandcampFailure)
        }
        return matchListing(seed, SearchSite.BANDCAMP, bandcampPage(result).tracks)
    }

    private suspend fun songs(release: RelatedRelease, seconds: Int): List<TasteSong> {
        val path = "https://bandcamp.com/api/mobile/24/tralbum_details" +
            "?band_id=${release.band}&tralbum_id=${release.album}&tralbum_type=a"
        val response = slots.withPermit { http.catalogJson(request(path, "application/json"), ::bandcampFailure) }
        return bandcampSongs(release, response, seconds)
    }

    private fun request(url: String, accept: String) = Request.Builder().url(url)
        .header("Accept", accept).header("User-Agent", "AudioStudio (Android)").build()

    suspend fun radio(seed: TasteSong, now: Long): TasteRadio? = coroutineScope {
        val hit = resolve(seed) ?: return@coroutineScope null
        val page = hit.page.publicUrl("bandcamp.com", track = true) ?: return@coroutineScope null
        val links = slots.withPermit {
            http.catalogMetadata(request(page, "text/html"), 1024 * 1024, ::bandcampFailure) { bandcampLinks(it, hit) }
        }
        if (!matchesLength(seed.seconds, durationGap(seed.seconds, links.seconds))) return@coroutineScope null
        val length = links.seconds.takeIf { it > 0 } ?: seed.seconds
        val albums = links.albums.take(albumLimit).map { album ->
            async {
                try {
                    songs(album, length)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: DiscoveryHttpError) {
                    if (e.code !in listOf(404, 410)) throw e
                    emptyList()
                } catch (_: IOException) {
                    null
                }
            }
        }.awaitAll()
        if (albums.isNotEmpty() && albums.all { it == null }) throw IOException("Bandcamp releases unavailable")
        // Alternate releases so one long album never occupies the top of the queue.
        val entries = (0 until 8).flatMap { i -> albums.mapNotNull { it?.getOrNull(i) } }
            .distinctBy { it.key }.take(32)
        if (entries.isEmpty()) return@coroutineScope null
        TasteRadio(seed.copy(id = hit.key, seconds = length, listing = hit.copy(duration = length)), entries, now)
    }

    fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}
