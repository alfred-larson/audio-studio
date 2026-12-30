package studio.audio

import org.json.JSONArray
import org.json.JSONObject

/** Public track metadata only. The library, URIs and audio stay out of this file. */
internal const val DISCOVERY_MAX_BYTES = 1_048_576

private fun TasteSong.record() = JSONArray().put(artist).put(title).put(seconds).put(id)
private fun List<TasteSong>.records() = JSONArray().also { a -> forEach { a.put(it.record()) } }

internal fun encodeTaste(state: TasteState): String {
    val result = JSONObject().put("v", 1).put("round", state.round).put("retryAfter", state.retryAfter)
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

private fun JSONArray?.song(): TasteSong? {
    if (this == null || length() != 4) return null
    val artist = optString(0, "")
    val title = optString(1, "")
    val id = optString(3, "")
    if (artist.isBlank() || artist.length > 160 || title.isBlank() || title.length > 260 ||
        !id.matches(discoveryVideoId) || artist.any(Char::isISOControl) || title.any(Char::isISOControl)) return null
    return TasteSong(artist, title, optInt(2, 0).coerceIn(0, 89000), id)
}

private inline fun <T : Any> JSONArray?.readList(cap: Int, parse: (JSONArray) -> T?): List<T> {
    if (this == null) return emptyList()
    return (0 until minOf(cap, length())).mapNotNull { i -> optJSONArray(i)?.let(parse) }
}

private fun JSONArray?.songs(cap: Int) = readList(cap) { it.song()?.takeIf(TasteSong::asCandidate) }.distinctBy { it.id }

internal fun decodeTaste(data: String): TasteState {
    if (data.isBlank() || data.length > DISCOVERY_MAX_BYTES) return TasteState()
    return try {
        val json = JSONObject(data)
        if (json.optInt("v") != 1) return TasteState()
        val seen = json.optJSONArray("seen")
        val keys = (0 until minOf(900, seen?.length() ?: 0)).mapNotNull { i ->
            seen?.optString(i, "")?.takeIf { it.length in 1..332 }
        }
        val picks = json.optJSONArray("picks").readList(50) {
            val song = it.optJSONArray(0).song()?.takeIf(TasteSong::asCandidate) ?: return@readList null
            val seed = it.optJSONArray(1).song() ?: return@readList null
            TastePick(song, seed, it.optInt(2, 1).coerceIn(1, 50))
        }
        val radios = json.optJSONArray("radios").readList(50) {
            val seed = it.optJSONArray(0).song() ?: return@readList null
            val songs = it.optJSONArray(2).songs(50)
            if (songs.isEmpty()) return@readList null
            TasteRadio(seed, songs, it.optLong(1, 0L))
        }
        val misses = json.optJSONArray("misses").readList(50) {
            val name = it.optString(0, "")
            if (name.length !in 2..332) null else name to it.optLong(1, 0L)
        }.toMap()
        TasteState(radios, keys, json.optJSONArray("positive").songs(40),
            json.optJSONArray("negative").songs(120), picks, json.optLong("round", 0L).coerceIn(0L, Long.MAX_VALUE / 2),
            misses, json.optLong("retryAfter", 0L), json.optJSONArray("known").songs(160))
    } catch (_: Exception) {
        TasteState()
    }
}
