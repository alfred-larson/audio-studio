package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.random.Random

internal data class DiscoveryResult(
    val state: TasteState, val picks: List<TastePick>, val eligible: Int,
    val tried: Int, val added: Int, val errors: Int, val unmatched: Int,
    val limited: Boolean = false
)

private data class Attempt(
    val request: TasteSong, val radio: TasteRadio? = null,
    val failed: Boolean = false, val pauseSeconds: Long = 0L
)

internal suspend fun YoutubeMusicMetadata.radio(seed: TasteSong, now: Long): TasteRadio? {
    val hit = find(seed) ?: return null
    val songs = related(hit.id).take(DISCOVERY_PAGE)
    if (songs.isEmpty()) return null
    // Keep the original local spelling for future cache lookups.
    val resolved = seed.copy(id = hit.id, seconds = hit.seconds.takeIf { it > 0 } ?: seed.seconds)
    return TasteRadio(resolved, songs, now)
}

/** A file without an artist never becomes a free-form network query. Only accept
 * an unambiguous title + duration match already present in the local neighbourhood. */
internal fun recoverArtists(local: List<TasteSeed>, radios: List<TasteRadio>): List<TasteSeed> {
    if (radios.isEmpty() || local.none { it.song.author.isEmpty() }) return local
    val artists = local.map { it.song.author }.toSet()
    val indexed = radios.flatMap { it.tracks + it.seed }.groupBy { it.base }
    return local.map { seed ->
        val s = seed.song
        if (s.author.isNotEmpty() || s.seconds <= 0 || s.base.length < 4) return@map seed
        val matches = indexed[s.base].orEmpty().filter {
            it.asCandidate && abs(it.seconds - s.seconds) <= 3 && it.work == s.work
        }
        val single = matches.map { it.author }.distinct().singleOrNull() ?: return@map seed
        if (single !in artists && (s.base.length < 8 || matches.size < 2)) return@map seed
        seed.copy(song = matches.minBy { abs(it.seconds - s.seconds) })
    }
}

internal fun interface RadioLoader {
    suspend fun load(seed: TasteSong): TasteRadio?
}

internal interface RadioBatch : RadioLoader {
    suspend fun loadAll(seeds: List<TasteSong>): List<TasteRadio?>
    override suspend fun load(seed: TasteSong) = loadAll(listOf(seed)).single()
}

private suspend fun attempt(seeds: List<TasteSong>, waitMs: Long, fetch: RadioLoader): List<Attempt> {
    fun failed(pause: Long = 0L) = seeds.map { Attempt(it, failed = true, pauseSeconds = pause) }
    return try {
        withTimeoutOrNull(waitMs) {
            val radios = if (fetch is RadioBatch) fetch.loadAll(seeds) else listOf(fetch.load(seeds.single()))
            check(radios.size == seeds.size)
            seeds.mapIndexed { i, seed -> Attempt(seed, radios[i]) }
        } ?: failed()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: DiscoveryHttpError) {
        val pause = when (error.code) {
            401, 403, 429 -> (error.retrySeconds ?: 1_800L).coerceIn(60L, 86_400L)
            503 -> (error.retrySeconds ?: 60L).coerceIn(1L, 86_400L)
            else -> 0L
        }
        failed(pause)
    } catch (_: Exception) {
        failed()
    }
}

/** Work on the caller's worker dispatcher. Only two requests can be in flight.
 * A local reshuffle does not need a connection. A provider refusal stops the batch. */
internal suspend fun discover(
    saved: List<TasteSeed>,
    state: TasteState,
    now: Long = System.currentTimeMillis(),
    variation: Long = Random.nextLong(),
    limit: Int = DISCOVERY_PAGE,
    loadLimit: Int? = null,
    site: SearchSite = SearchSite.YOUTUBE,
    peers: List<TasteRadio> = emptyList(),
    fetch: RadioLoader
): DiscoveryResult = coroutineScope {
    val random = Random(variation)
    val context = currentCoroutineContext()
    val size = limit.coerceIn(1, DISCOVERY_PAGE)
    val valid = state.radios.filter { now - it.collected in 0..DISCOVERY_EXPIRE }
    val seeds = if (site == SearchSite.YOUTUBE) saved else saved.map { it.forCatalog(site) }
    val related = peers.filter {
        (it.seed.listing?.site ?: SearchSite.YOUTUBE) != site && now - it.collected in 0..DISCOVERY_EXPIRE
    }
    val profile = TasteProfile(recoverArtists(seeds, valid), state, related)
    val cached = valid.filter(profile::usable)
    val fresh = cached.filter { now - it.collected in 0..DISCOVERY_FRESH }
    val seen = state.seen.toSet()
    val available = fresh.asSequence().flatMap { it.tracks.take(15).asSequence() }
        .filter { it.id !in seen && it.key !in seen && !profile.owns(it) }
        .distinctBy { it.key }.take(3*size).count()
    val likedSeed = state.positive.firstOrNull()
    val blocked = state.retryAfter - now in 1..86_400_000L
    val budget = if (blocked) 0 else loadLimit?.coerceIn(0, DISCOVERY_MAX_RADIOS) ?: when {
        fresh.isEmpty() -> if (size > 20) 6 else 4
        fresh.size < 3 -> 3 - fresh.size
        available < size -> 3
        profile.needsVariety(fresh, now) -> 2
        likedSeed != null && fresh.none { it.seed.key == likedSeed.key } -> 1
        state.round % 3 == 0L -> 1
        else -> 0
    }

    val maxProbes = if (site == SearchSite.YOUTUBE) budget else minOf(budget, 4)
    val waitMs = when (site) {
        SearchSite.YOUTUBE -> 12_000L
        SearchSite.SOUNDCLOUD -> if (loadLimit == null) 58_000L else 32_000L
        SearchSite.BANDCAMP -> 32_000L
    }
    val pending = if (maxProbes == 0) mutableListOf() else
        profile.plan(now, random, minOf(DISCOVERY_MAX_RADIOS, maxProbes + 8)).toMutableList()
    val results = ArrayList<Attempt>()
    val covered = fresh.mapTo(hashSetOf()) { it.seed.author }
    var retryAfter = if (blocked) state.retryAfter else 0L
    val start = System.nanoTime()
    while (pending.isNotEmpty() && results.size < maxProbes) {
        context.ensureActive()
        if (loadLimit == null && (System.nanoTime() - start) / 1_000_000L > 14_000L) break
        val batch = mutableListOf<TasteSong>()
        val batchSize = if (fetch is RadioBatch) 4 else 2
        while (pending.isNotEmpty() && batch.size < batchSize && results.size + batch.size < maxProbes) {
            // Prefer a new part of the library after observing the first few lists.
            val i = pending.indexOfFirst { it.author !in covered || it.id == likedSeed?.id }
            val seed = pending.removeAt(i.coerceAtLeast(0))
            batch.add(seed)
            covered.add(seed.author)
        }
        // Two independent pairs keep one slow catalogue response from losing
        // the entire selection. The background budget always fits one call.
        val groupSize = if (fetch is RadioBatch) 2 else 1
        val completed = batch.chunked(groupSize).map { group ->
            async { attempt(group, waitMs, fetch) }
        }.awaitAll().flatten()
        results += completed
        val pause = completed.maxOf { it.pauseSeconds }
        if (pause > 0L) {
            retryAfter = now + pause * 1000L
            break
        }
        if (completed.all { it.failed }) break
        for (result in completed) {
            result.radio?.tracks?.take(12)?.forEach { covered.add(it.author) }
        }
    }
    context.ensureActive()
    val added = results.mapNotNull { it.radio }.filter(profile::usable)
    val pool = (added + cached).distinctBy { it.seed.key }.distinctBy { it.seed.id }.take(DISCOVERY_MAX_RADIOS)
    val picks = profile.rank(pool, size, random) { context.ensureActive() }
    val missing = results.filter { !it.failed && it.radio == null }
    val misses = state.misses.filterValues { now - it in 0..DISCOVERY_MISS }.toMutableMap()
    for (r in missing) misses[r.request.key] = now
    for (r in added) misses.remove(r.seed.key)
    val next = state.copy(
        radios = pool, retryAfter = retryAfter,
        misses = misses.entries.sortedByDescending { it.value }.take(50).associate { it.key to it.value }
    ).withPicks(picks)
    DiscoveryResult(next, picks, profile.eligibleCount, results.size, added.size, results.count { it.failed },
        missing.size, retryAfter > now)
}
