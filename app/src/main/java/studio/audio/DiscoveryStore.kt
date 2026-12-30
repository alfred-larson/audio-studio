package studio.audio

import org.json.JSONArray
import org.json.JSONObject

/** Public track metadata only. The library, URIs and audio stay out of this file. */
internal const val DISCOVERY_MAX_BYTES = 1_048_576

// The original four fields are unchanged for existing YouTube profiles.
private fun TasteSong.record() = JSONArray().put(artist).put(title).put(seconds).put(id).apply {
    listing?.let {
        put(it.origin().record()).put(it.artwork.orEmpty()).put(it.detail)
        if (it.needsSupport) put(true)
    }
}
private fun List<TasteSong>.records() = JSONArray().also { a -> forEach { a.put(it.record()) } }

internal fun encodeTaste(state: TasteState): String {
    val result = JSONObject().put("v", 1).put("round", state.round).put("retryAfter", state.retryAfter)
        .put("preparedAt", state.preparedAt)
        .put("positive", state.positive.take(40).records())
        .put("negative", state.negative.take(120).records())
        .put("known", state.known.take(160).records())
        .put("seen", JSONArray(state.seen.take(900)))
    val skipped = JSONArray()
    state.misses.entries.sortedByDescending { it.value }.take(50).forEach {
        skipped.put(JSONArray().put(it.key).put(it.value))
    }
    val picks = JSONArray()
    for (p in state.picks.take(50)) {
        picks.put(JSONArray().put(p.song.record()).put(p.reason.record()).put(p.sources))
    }
    result.put("picks", picks).put("misses", skipped)
    val radios = JSONArray()
    for (r in state.radios.take(50)) {
        radios.put(JSONArray().put(r.seed.record()).put(r.collected).put(r.tracks.take(50).records()))
    }
    return result.put("radios", radios).toString()
}

private fun JSONArray?.song(site: SearchSite): TasteSong? {
    if (this == null) return null
    if (site == SearchSite.YOUTUBE && length() != 4 || site != SearchSite.YOUTUBE && length() !in 7..8) return null
    val artist = optString(0, "")
    val title = optString(1, "")
    val id = optString(3, "")
    if (artist.isBlank() || artist.length > 160 || title.isBlank() || title.length > 260 ||
        artist.any(Char::isISOControl) || title.any(Char::isISOControl)) return null
    val seconds = optInt(2, 0).coerceIn(0, 89000)
    if (site == SearchSite.YOUTUBE)
        return TasteSong(artist, title, seconds, id).takeIf { it.resolved }
    val origin = optJSONArray(4).catalogOrigin() ?: return null
    if (origin.site != site || origin.key != id) return null
    val track = origin.listing(title, artist, seconds, optString(5, ""), optString(6, "")) ?: return null
    return TasteSong(artist, title, seconds, id, if (optBoolean(7)) track.copy(needsSupport = true) else track)
}

private inline fun <T : Any> JSONArray?.readList(cap: Int, parse: (JSONArray) -> T?): List<T> {
    if (this == null) return emptyList()
    return (0 until minOf(cap, length())).mapNotNull { i -> optJSONArray(i)?.let(parse) }
}

private fun JSONArray?.songs(cap: Int, site: SearchSite) =
    readList(cap) { it.song(site)?.takeIf(TasteSong::asCandidate) }.distinctBy { it.id }

internal fun decodeTaste(data: String, site: SearchSite = SearchSite.YOUTUBE): TasteState {
    if (data.isBlank() || data.length > DISCOVERY_MAX_BYTES) return TasteState()
    return try {
        val json = JSONObject(data)
        if (json.optInt("v") != 1) return TasteState()
        val seen = json.optJSONArray("seen")
        val keys = (0 until minOf(900, seen?.length() ?: 0)).mapNotNull { i ->
            seen?.optString(i, "")?.takeIf { it.length in 1..332 }
        }
        val picks = json.optJSONArray("picks").readList(50) {
            val song = it.optJSONArray(0).song(site)?.takeIf(TasteSong::asCandidate) ?: return@readList null
            val seed = it.optJSONArray(1).song(site) ?: return@readList null
            TastePick(song, seed, it.optInt(2, 1).coerceIn(1, 50))
        }
        val radios = json.optJSONArray("radios").readList(50) {
            val seed = it.optJSONArray(0).song(site) ?: return@readList null
            val songs = it.optJSONArray(2).songs(50, site)
            if (songs.isEmpty()) return@readList null
            TasteRadio(seed, songs, it.optLong(1, 0L))
        }
        val misses = json.optJSONArray("misses").readList(50) {
            val name = it.optString(0, "")
            if (name.length !in 2..332) null else name to it.optLong(1, 0L)
        }.toMap()
        TasteState(radios, keys, json.optJSONArray("positive").songs(40, site),
            json.optJSONArray("negative").songs(120, site), picks, json.optLong("round", 0L).coerceIn(0L, Long.MAX_VALUE / 2),
            misses, json.optLong("retryAfter", 0L), json.optJSONArray("known").songs(160, site),
            if (picks.isEmpty()) 0L else json.optLong("preparedAt", 0L).coerceAtLeast(0L))
    } catch (_: Exception) {
        TasteState()
    }
}
