package studio.audio

internal const val DISCOVERY_HOUR = 60 * 60 * 1000L
internal const val DISCOVERY_DAY = 24 * DISCOVERY_HOUR

/** Three visits in the past day count as frequent. Keep at most three times.
 * Rotation, a quick return or opening the document picker is not a new visit. */
internal fun discoveryVisits(previous: List<Long>, now: Long, record: Boolean): List<Long> {
    val recent = previous.filter { it > 0 && it <= now && now - it < DISCOVERY_DAY }
        .distinct().sortedDescending().take(3)
    if (!record || (recent.isNotEmpty() && now - recent.first() < DISCOVERY_HOUR / 4)) return recent
    return (listOf(now) + recent).take(3)
}

internal fun discoveryInterval(visits: List<Long>, now: Long): Long =
    if (discoveryVisits(visits, now, false).size >= 3) 6 * DISCOVERY_HOUR else DISCOVERY_DAY

internal fun scheduledSites(
    enabled: Boolean, allowed: Set<String>, selected: Set<SearchSite>
): List<SearchSite> = if (!enabled) emptyList() else SearchSite.entries.filter {
    it in selected && it.preference in allowed
}

/** Re-rank locally until the supply runs low, the listener changes direction,
 * or a day has passed since the last successful lookup. */
internal fun needsDiscoveryLookup(
    state: TasteState, library: List<TasteSeed>, now: Long, metered: Boolean
): Boolean {
    if (metered || state.retryAfter - now in 1..DISCOVERY_DAY) return false
    val fresh = state.radios.filter { now - it.collected in 0..DISCOVERY_FRESH }
    if (fresh.size < 4 || fresh.none { now - it.collected < DISCOVERY_DAY }) return true
    val anchors = fresh.mapTo(hashSetOf()) { it.seed.key }
    fun missing(song: TasteSong) = song.key !in anchors &&
        state.misses[song.key]?.let { now - it in 0..DISCOVERY_MISS } != true
    if (state.positive.take(3).any(::missing)) return true
    if (library.any { (it.liked || it.recent in 0..2) && missing(it.song) }) return true
    val seen = state.seen.toSet()
    return fresh.asSequence().flatMap { it.tracks.take(15).asSequence() }
        .filter { it.id !in seen && it.key !in seen }.distinctBy { it.key }.take(12).count() < 12
}
