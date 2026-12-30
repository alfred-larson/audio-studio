package studio.audio

import kotlin.random.Random

internal enum class MixStyle(private val caption: StudioLabel) {
    DAILY(StudioLabel("Мой микс", "My mix", "Мій мікс")), REDISCOVER(StudioLabel("Вспомнить", "Rediscover", "Згадати")), OFFLINE(StudioLabel("Без сети", "Offline", "Офлайн"));

    val title: String get() = caption.text
}

internal const val MIX_LENGTH = 30

private data class MixOption(
    val song: LibraryTrack,
    val artist: String,
    val pool: Int,
    val adjustment: Int
)

/** SAF providers can be cloud services. Only promise local playback for
 * device media, local storage, saved projects and app-owned offline files. */
internal fun LibraryTrack.onDevice(offline: Set<String>): Boolean = when {
    remote -> offline.isNotEmpty() && cacheKey in offline
    projectKey != null -> true
    shared -> false
    else -> uri.startsWith("content://media/") ||
        uri.startsWith("content://com.android.externalstorage.documents/") ||
        uri.startsWith("content://com.android.providers.media.documents/")
}

/** Daily selection from saved tracks. The same day and library produce the
 * same picks. No new history, per-track counters or background work. */
internal fun libraryMix(
    style: MixStyle,
    tracks: List<LibraryTrack>,
    likes: Set<String>,
    recent: ListeningHistory,
    seed: Long,
    offline: Set<String> = emptySet(),
    checkpoint: () -> Unit = {}
): List<LibraryTrack> {
    if (tracks.isEmpty()) return emptyList()
    val heard = if (recent.enabled) recent.ids.withIndex().associate { it.value to it.index }
        else emptyMap()
    // Never guess the artist from a filename. Avoid grouping unknown artists.
    val artistKeys = hashMapOf<String, String>()
    fun key(track: LibraryTrack) = artistKeys.getOrPut(track.artist) {
        searchKey(track.artist.take(180))
    }
    val familiar = hashSetOf<String>()
    for ((i, track) in tracks.withIndex()) {
        if (i % 192 == 0) checkpoint()
        if (track.uri in likes || track.uri in heard) familiar.add(key(track))
    }
    familiar.remove("")
    val candidates = ArrayList<MixOption>()
    val seen = hashSetOf<String>()
    for ((i, song) in tracks.withIndex()) {
        if (i % 192 == 0) checkpoint()
        if (!seen.add(song.uri) || style == MixStyle.OFFLINE && !song.onDevice(offline)) continue
        val artist = key(song)
        val index = heard[song.uri]
        val pool = when {
            song.uri in likes -> 0
            artist in familiar -> 1
            else -> 2
        }
        val adjustment = if (style == MixStyle.REDISCOVER) {
            when {
                index != null -> index * 36
                pool == 0 -> 2800
                else -> 5000
            }
        } else when {
            index == null -> 300
            index < 3 -> -1200
            else -> index * 6
        }
        candidates.add(MixOption(song, artist, pool, adjustment))
    }
    // A shuffled tie-breaker keeps large libraries varied, including music
    // without tags. At most 30 passes. No all-pairs artist comparisons.
    candidates.shuffle(Random(seed))
    val playlist = ArrayList<LibraryTrack>(MIX_LENGTH)
    val lastArtist = hashMapOf<String, Int>()
    repeat(minOf(candidates.size, MIX_LENGTH)) { position ->
        checkpoint()
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in candidates.indices) {
            if (i % 2048 == 0) checkpoint()
            val option = candidates[i]
            var score = option.adjustment
            if (style != MixStyle.REDISCOVER && option.pool == position % 3) score += 1000
            // Give different performers room between appearances when possible.
            val last = lastArtist[option.artist]
            if (last != null) score -= when (position - last) {
                1 -> 10_000
                2 -> 1500
                3 -> 120
                else -> 0
            }
            if (position == 0 && heard[option.song.uri] == 0) score -= 20_000
            if (score > bestScore) {
                best = i
                bestScore = score
            }
        }
        val pick = candidates.removeAt(best)
        if (pick.artist.isNotEmpty()) lastArtist[pick.artist] = position
        playlist.add(pick.song)
    }
    return playlist
}
