package studio.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.random.Random

internal const val DISCOVERY_PAGE = 50
internal const val ALREADY_KNOWN = 2
internal const val DISCOVERY_MAX_RADIOS = 50
internal const val DISCOVERY_FRESH = 72L * 3_600_000L
internal const val DISCOVERY_MISS = 6L * 3_600_000L
internal const val DISCOVERY_EXPIRE = 7L * 24L * 3_600_000L

internal data class TasteRadio(val seed: TasteSong, val tracks: List<TasteSong>, val collected: Long)
internal data class TastePick(val song: TasteSong, val reason: TasteSong, val sources: Int)

/** Give each service a distinct preview while retaining the complete native lists. */
internal fun previewPicks(picks: List<TastePick>, previous: Set<String>, count: Int): List<TastePick> {
    val fresh = picks.asSequence().filterNot { it.song.key in previous }.take(count).toList()
    if (fresh.size == count) return fresh
    return fresh + picks.asSequence().filter { it.song.key in previous }.take(count - fresh.size)
}

internal data class TasteState(
    val radios: List<TasteRadio> = emptyList(),
    val seen: List<String> = emptyList(),
    val positive: List<TasteSong> = emptyList(),
    val negative: List<TasteSong> = emptyList(),
    val picks: List<TastePick> = emptyList(),
    val round: Long = 0L,
    val misses: Map<String, Long> = emptyMap(),
    val retryAfter: Long = 0L,
    val known: List<TasteSong> = emptyList(),
    val preparedAt: Long = 0L
) {
    fun vote(track: TasteSong, value: Int): TasteState {
        fun adjust(list: List<TasteSong>, add: Boolean, limit: Int): List<TasteSong> {
            val others = list.filterNot { it.id == track.id || it.key == track.key }
            return if (add) (listOf(track) + others).take(limit) else others
        }
        require(value in -1..ALREADY_KNOWN)
        return copy(
            positive = adjust(positive, value == 1, 40),
            negative = adjust(negative, value == -1, 120),
            known = adjust(known, value == ALREADY_KNOWN, 160)
        )
    }

    fun withPicks(next: List<TastePick>): TasteState {
        if (next.isEmpty()) return this
        val showing = next.take(DISCOVERY_PAGE)
        return copy(
            seen = (showing.flatMap { it.song.signatures() } + seen).distinct().take(900),
            picks = showing, round = round + 1, preparedAt = 0L
        )
    }

    fun alreadyKnown(song: TasteSong) = known.any { it.id == song.id || it.key == song.key }
    fun hidden(song: TasteSong) = alreadyKnown(song) || negative.any { it.id == song.id || it.key == song.key }
    fun liked(song: TasteSong) = positive.any { it.id == song.id || it.key == song.key }

    // A background mix is only counted as seen once it actually reaches the screen.
    fun prepared(result: DiscoveryResult, now: Long): TasteState =
        if (result.picks.isEmpty()) result.state
        else result.state.copy(seen = seen, round = round, preparedAt = now)

    fun opened() = if (preparedAt == 0L) this else withPicks(picks)
}

private fun TasteSong.signatures(): List<String> =
    if (base.length >= 9) listOf(id, key, "#$base") else listOf(id, key)

private class ArtistPreference(tracks: List<TasteSeed>) {
    val strength = ln(1.0 + tracks.size)
    val affinity = strength * .52 + ln(1.0 + tracks.count { it.liked }) * 1.45
}

// A short listening session is one signal, not a second vote for every song by its artists.
private val TasteSeed.justPlayed get() = !liked && recent in 0..7
private fun TasteSeed.recency() = if (recent < 0) 0.0 else .30 / (1.0 + recent * .15)

internal class TasteProfile(
    saved: List<TasteSeed>, private val state: TasteState, peers: List<TasteRadio> = emptyList()
) {
    private val seeds = (state.positive.map { TasteSeed(it, true) } + saved).distinctBy { it.song.key }
    // A known track is excluded without voting for or against its artist.
    private val forbidden = seeds.map { it.song } + state.negative + state.known
    private val videoIds = forbidden.mapNotNull { it.id.takeIf(String::isNotEmpty) }.toSet()
    private val known = forbidden.flatMap { listOf(it.key, it.work + ":" + it.author) }.toSet()
    private val titles = forbidden.filter { it.base.length >= 5 || it.author.isEmpty() }.map { it.base }.toSet()
    private val friends = seeds.filter { it.song.author.isNotBlank() }.groupBy { it.song.author }
        .mapValues { ArtistPreference(it.value) }
    private val eligible = seeds.filter { it.song.canQuery || it.song.resolved }
    private val byKey = eligible.associateBy { it.song.key }
    // A second enabled catalogue can confirm a track from the same listening history.
    // These are local ranking signals only. They are never added to search terms.
    private val corroboration by lazy {
        val tracks = hashSetOf<String>()
        val artists = hashSetOf<String>()
        for (radio in peers) {
            if (radio.seed.key !in byKey) continue
            for (song in radio.tracks.take(20)) {
                if (!song.asCandidate || song.listing?.needsSupport == true) continue
                tracks += song.key
                artists += song.author
            }
        }
        tracks to artists
    }
    private val rejectedArtists = state.negative.groupingBy { it.author }.eachCount()
    private val positive = state.positive.map { it.id }.toSet()
    private val negative = state.negative.map { it.id }.toSet()
    private val shown = state.seen.toSet()
    private val last = state.picks.flatMap { it.song.signatures() }.toSet()
    val eligibleCount get() = eligible.size

    fun owns(s: TasteSong) = s.id in videoIds || s.key in known || s.base in titles ||
        s.work + ":" + s.author in known

    fun usable(r: TasteRadio) = r.seed.key in byKey && r.seed.id !in negative && r.tracks.isNotEmpty()

    private fun affinity(s: TasteSeed) = 1.0 + (friends[s.song.author]?.affinity ?: 0.0) +
        (if (s.liked) 1.35 else 0.0) + s.recency() + (if (s.song.id in positive) 1.45 else 0.0)

    private fun missed(seed: TasteSeed, now: Long) =
        state.misses[seed.song.key]?.let { now - it in 0..DISCOVERY_MISS } == true

    fun needsVariety(fresh: List<TasteRadio>, now: Long): Boolean {
        if (fresh.size < 3) return false
        val artists = fresh.groupingBy { it.seed.author }.eachCount()
        if (artists.values.none { it * 2 > fresh.size } &&
            fresh.count { byKey[it.seed.key]?.justPlayed == true } * 2 <= fresh.size) return false
        return eligible.any { !it.justPlayed && it.song.author !in artists && !missed(it, now) }
    }

    private data class Draw(val seed: TasteSeed, val order: Double)

    /** Draw artists first, then alternate favourites, the wider library and recent listens.
     * The caller may use just the first one, four or six entries. */
    fun plan(now: Long, random: Random, count: Int): List<TasteSong> {
        if (count < 1) return emptyList()
        val cached = state.radios.filter { usable(it) && now - it.collected in 0..DISCOVERY_FRESH }
        val fresh = cached.mapTo(hashSetOf()) { it.seed.key }
        val covered = cached.groupingBy { it.seed.author }.eachCount()
        val nearby = cached.flatMap { r -> r.tracks.take(10).map { it.author } }.toSet()
        val voted = state.positive.firstOrNull()?.key
        val choices = eligible.filter {
            it.song.key !in fresh && !missed(it, now)
        }.groupBy { it.song.author }
        val artists = ArrayList<Draw>(choices.size)
        val extras = ArrayList<Draw>()
        for ((artist, tracks) in choices) {
            // Sampling without replacement. An album does not get a ticket per track.
            val cost = 1.0 + (covered[artist] ?: 0) * 2.0 + (if (artist in nearby) .8 else .0)
            var first: Draw? = null
            for (seed in tracks) {
                val order = if (seed.song.key == voted) -1.0 else
                    -ln(1.0 - random.nextDouble()) * tracks.size * cost / affinity(seed)
                val draw = Draw(seed, order)
                if (first == null || draw.order < first.order) {
                    if (first != null && choices.size < count) extras += first
                    first = draw
                } else if (choices.size < count) extras += draw
            }
            artists += checkNotNull(first)
        }
        val favorites = ArrayDeque<Draw>()
        val recent = ArrayDeque<Draw>()
        val library = ArrayDeque<Draw>()
        artists.sortBy { it.order }
        for (draw in artists) when {
            draw.seed.liked -> favorites.addLast(draw)
            draw.seed.justPlayed -> recent.addLast(draw)
            else -> library.addLast(draw)
        }
        val result = ArrayList<TasteSong>(minOf(count, eligible.size))
        var recentCount = cached.count { byKey[it.seed.key]?.justPlayed == true }
        while (result.size < minOf(artists.size, count)) {
            val next = when {
                favorites.isNotEmpty() && result.size % 3 == 0 -> favorites
                recent.isNotEmpty() && recentCount * 5 < cached.size + result.size -> recent
                library.isNotEmpty() -> library
                favorites.isNotEmpty() -> favorites
                else -> recent
            }.removeFirst().seed
            if (next.justPlayed) recentCount++
            result += next.song
        }
        if (result.size < count) {
            extras.sortBy { it.order }
            for (draw in extras.take(count - result.size)) result += draw.seed.song
        }
        return result
    }

    private data class Evidence(val seed: TasteSong, val score: Double, val position: Int, val close: Boolean)
    private class Candidate(val song: TasteSong) { val links = arrayListOf<Evidence>() }
    private class Option(val pick: TastePick, val score: Double, val familiar: Boolean, val group: String,
                         val prior: Boolean, val sourceCost: Double, val discovery: Double)

    private fun trust(radio: TasteRadio): Double {
        val anchor = byKey.getValue(radio.seed.key)
        val links = radio.tracks.take(25).map { it.author }
            .filter { it != radio.seed.author && it in friends }.distinct()
        val knownTracks = radio.tracks.take(16).count { it.key in byKey }
        val good = radio.tracks.count { it.id in positive }
        val bad = radio.tracks.count { it.id in negative }
        return affinity(anchor) * .38 + minOf(.6, ln(1.0 + links.size) * .32) +
            minOf(1.15, ln(1.0 + knownTracks) * .56) +
            minOf(1.5, good * .6) - minOf(2.0, bad * .65)
    }

    private fun options(
        radios: List<TasteRadio>, variety: DiscoveryVariety, random: Random, checkActive: () -> Unit
    ): List<Option> {
        val pool = linkedMapOf<String, Candidate>()
        val usedIds = hashMapOf<String, String>()
        val blocked = radios.map { it.seed.id }.toSet()
        for (r in radios) {
            checkActive()
            val trust = trust(r)
            // The same chart block can occur at the bottom of unrelated queues.
            // Tail-only coincidences must never make a song eligible.
            val head = minOf(15, maxOf(3, (r.tracks.size * .40).toInt()))
            val unique = hashSetOf<String>()
            for ((pos, s) in r.tracks.take(25).withIndex()) {
                if (!s.asCandidate || s.id in blocked || owns(s) || s.signatures().any { it in last }) continue
                if ((rejectedArtists[s.author] ?: 0) >= 2 && state.positive.none { it.author == s.author }) continue
                val key = usedIds.getOrPut(s.id) { s.key }
                if (!unique.add(key)) continue
                val delta = if (r.seed.seconds > 0) abs(ln(s.seconds.toDouble()/r.seed.seconds)) else 0.0
                val link = trust + 4.2 / (1.0 + .27 * pos) - minOf(.62, delta * .42)
                pool.getOrPut(key) { Candidate(s) }.links += Evidence(r.seed, link, pos, pos < head || (s.author in friends && pos < 21))
            }
        }
        checkActive()
        // An unfamiliar artist is a stronger lead if several of their separate songs
        // appear in the musical neighbourhoods of several different library artists.
        val supportByArtist = pool.values.groupBy { it.song.author }.mapValues { (_, songs) ->
            val evidence = songs.flatMap { it.links }.filter { it.position < 20 }
            val sources = evidence.map { it.seed.author }.distinct().size
            val titles = songs.count { song -> song.links.any { it.position < 20 } }
            if (sources < 2) 0.0 else
                minOf(2.4, ln(sources.toDouble()) * .70 + ln(titles.toDouble()) * .65)
        }
        return pool.values.mapNotNull { c ->
            val s = c.song
            val otherTrack = s.key in corroboration.first
            val otherArtist = s.author in corroboration.second
            val close = c.links.filter { it.close || (otherTrack && it.position < 22) }
            if (close.isEmpty()) return@mapNotNull null
            val top = close.maxBy { it.score }
            val support = c.links.distinctBy { it.seed.author }.size
            val strength = close.sumOf { 1.0/(1.0 + it.position * .25) }
            val across = close.distinctBy { variety.group(it.seed) }.size
            // An artist already in the library is useful evidence of relevance.
            // Many weak appearances in unrelated queues should not overwhelm a close match.
            val artist = friends[s.author]
            val peerSupport = supportByArtist.getValue(s.author)
            if (s.listing?.needsSupport == true && artist == null && support < 2 && peerSupport == 0.0 && !otherTrack && !otherArtist) {
                return@mapNotNull null
            }
            val familiar = if (artist == null) peerSupport else
                1.10 + minOf(1.65, artist.affinity * .95) + peerSupport * .36
            // One isolated saved track is weaker evidence for an unfamiliar
            // artist than a recurring source or an explicit listening signal.
            val start = byKey.getValue(top.seed.key)
            val strong = start.liked || (friends[top.seed.author]?.strength ?: 0.0) >= 1.0
            val confirmed = strong || c.links.size > 1 || s.author in friends || otherTrack || otherArtist
            val discovery = when {
                strong -> 1.0
                confirmed -> .68
                else -> .30
            }
            val corroborated = when {
                otherTrack -> 1.65
                otherArtist && artist == null -> .90
                else -> 0.0
            }
            val score = top.score + corroborated + ln(1.0 + strength) * 2.10 +
                ln(support.toDouble()) * .84 - ln(across.toDouble()) * .96 + familiar -
                (if (confirmed) 0.0 else .7) -
                (if (s.author in rejectedArtists) 1.7 else 0.0) + random.nextDouble() * .52
            val weight = 1.0 + (friends[top.seed.author]?.strength ?: 0.0) * .55
            Option(TastePick(s, top.seed, support), score, s.author in friends, variety.group(top.seed),
                s.signatures().any { it in shown }, .60 / weight, discovery)
        }
    }

    fun rank(radios: List<TasteRadio>, limit: Int, random: Random, checkActive: () -> Unit = {}): List<TastePick> {
        checkActive()
        // Several seeds can resolve to exactly the same queue. Counting its
        // opening tracks once prevents a repeated list crowding out other music.
        val heads = hashSetOf<List<String>>()
        val relevant = radios.asSequence().filter(::usable).distinctBy { it.seed.id }
            .filter { it.tracks.size < 8 || heads.add(it.tracks.take(12).map { track -> track.key }.sorted()) }
            .take(DISCOVERY_MAX_RADIOS).toList()
        val variety = DiscoveryVariety(relevant)
        val all = options(relevant, variety, random, checkActive)
        val fresh = all.filterNot { it.prior }
        // Never repeat the preceding page. Prefer a shorter fresh page when the pool runs low.
        val candidates = fresh.ifEmpty { all }
        val count = minOf(limit, candidates.size)
        if (count == 0) return emptyList()
        val byArtist = hashMapOf<String, Int>()
        val byGroup = hashMapOf<String, Int>()
        val sourceCounts = hashMapOf<String, Int>()
        val works = hashSetOf<String>()
        val chosen = mutableListOf<Option>()
        val groups = candidates.map { it.group }.toSet()
        val cap = when {
            groups.size >= 5 -> maxOf(3, (count * .43).toInt())
            groups.size >= 3 -> maxOf(3, (count * .56).toInt())
            else -> count
        }
        // Select the songs first. Spacing must not push an excellent match off the page.
        val pool = candidates.toMutableList()
        var familiar = 0
        while (pool.isNotEmpty() && chosen.size < count) {
            checkActive()
            fun value(o: Option): Double {
                val n = byGroup[o.group] ?: 0
                val m = byArtist[o.pick.song.author] ?: 0
                val repeats = sourceCounts[o.pick.reason.author] ?: 0
                return o.score - minOf(1.85, .12 * n) - .83 * m -
                    repeats * (1.0 - .55 * o.discovery) +
                    (if (n == 0 && count >= 10) 1.65 * o.discovery else 0.0) -
                    (if (n >= cap) 12.0 else 0.0) -
                    (if (o.familiar && familiar >= count * .48) 1.55 else 0.0)
            }
            // Once a title or artist is exhausted, discard all its remaining
            // duplicates together instead of rescoring the entire pool per duplicate.
            pool.removeAll { option ->
                val song = option.pick.song
                val limitForArtist = if ((friends[song.author]?.strength ?: 0.0) >= 1.0) 4 else 2
                song.base in works || (byArtist[song.author] ?: 0) >= limitForArtist
            }
            val best = pool.maxByOrNull(::value) ?: break
            val song = best.pick.song
            works.add(song.base)
            byArtist[song.author] = (byArtist[song.author] ?: 0) + 1
            byGroup[best.group] = (byGroup[best.group] ?: 0) + 1
            val reason = best.pick.reason.author
            sourceCounts[reason] = (sourceCounts[reason] ?: 0) + 1
            if (best.familiar) familiar++
            chosen += best
        }
        val result = ArrayList<TastePick>()
        val bySource = hashMapOf<String, Int>()
        byArtist.clear()
        familiar = 0
        while (chosen.isNotEmpty()) {
            checkActive()
            val choice = chosen.maxBy { o ->
                val artist = o.pick.song.author
                o.score - (byArtist[artist] ?: 0) * 2.1 -
                    (bySource[o.pick.reason.author] ?: 0) * o.sourceCost -
                    minOf(6.5, variety.penalty(o.group) * .24) -
                    (if (o.familiar && familiar * 2 > result.size) 4.65 else 0.0) -
                    (if (result.lastOrNull()?.song?.author == artist) 8.0 else 0.0)
            }
            chosen.remove(choice)
            if (choice.familiar) familiar++
            val pick = choice.pick
            byArtist[pick.song.author] = (byArtist[pick.song.author] ?: 0) + 1
            bySource[pick.reason.author] = (bySource[pick.reason.author] ?: 0) + 1
            variety.choose(choice.group)
            result += pick
        }
        return result
    }
}
