package studio.audio

import org.junit.Test

class DiscoveryCadenceTest {
    private val now = 15 * DISCOVERY_DAY

    @Test fun noBackgroundRequestsBeforeExplicitSourceSelectionOrAfterOptOut() {
        val all = SearchSite.entries.toSet()
        check(scheduledSites(true, emptySet(), all).isEmpty())
        val allowed = setOf(SearchSite.SOUNDCLOUD.preference, "unknown")
        check(scheduledSites(true, allowed, all) == listOf(SearchSite.SOUNDCLOUD))
        check(scheduledSites(false, allowed, all).isEmpty())
        check(scheduledSites(true, allowed, all - SearchSite.SOUNDCLOUD).isEmpty())
        check(scheduledSites(true, all.map { it.preference }.toSet(), emptySet()).isEmpty())
    }

    @Test fun realVisitsSwitchToSixHoursAndDecayBackToADay() {
        val first = discoveryVisits(emptyList(), now, true)
        check(discoveryInterval(first, now) == DISCOVERY_DAY)
        val quick = discoveryVisits(first, now + 60_000, true)
        check(quick == first)
        val second = discoveryVisits(quick, now + DISCOVERY_HOUR / 4, true)
        check(discoveryInterval(second, now + DISCOVERY_HOUR) == DISCOVERY_DAY)
        val frequent = discoveryVisits(second, now + DISCOVERY_HOUR, true)
        check(discoveryInterval(frequent, now + DISCOVERY_HOUR) == 6 * DISCOVERY_HOUR)
        check(discoveryInterval(frequent, now + DISCOVERY_DAY) == DISCOVERY_DAY)
        check(discoveryVisits(frequent, now + 2 * DISCOVERY_HOUR, true).size == 3)
        check(discoveryVisits(listOf(0L, now, now, now + 1, now - DISCOVERY_DAY), now, false) == first)
    }

    @Test fun backgroundUsesCacheUnlessThereIsAReasonForANetworkRequest() {
        fun song(n: Int) = TasteSong("Artist $n", "Track $n", 140, "a" + n.toString().padStart(10, '0'))
        val saved = (1..5).map { TasteSeed(song(it)) }
        val state = TasteState(radios = saved.take(4).mapIndexed { i, seed ->
            TasteRadio(seed.song, List(10) { song(100 + i * 10 + it) }, now)
        })
        check(!needsDiscoveryLookup(state, saved, now, false))
        check(needsDiscoveryLookup(state, saved, now + DISCOVERY_DAY, false))
        check(!needsDiscoveryLookup(state, saved, now + DISCOVERY_DAY, true))
        val recent = saved.dropLast(1) + saved.last().copy(recent = 0)
        check(needsDiscoveryLookup(state, recent, now, false))
        check(!needsDiscoveryLookup(state.copy(misses = mapOf(song(5).key to now)), recent, now, false))
        check(!needsDiscoveryLookup(state.copy(retryAfter = now + DISCOVERY_HOUR), recent, now, false))
        val exhausted = state.copy(seen = state.radios.flatMap { it.tracks }.map { it.id })
        check(needsDiscoveryLookup(exhausted, saved, now, false))
    }

    @Test fun preparedPicksAreOnlyConsumedOnceAndFailuresKeepLastGoodMix() {
        val seed = TasteSong("First", "Coast", 158, "abc00000001")
        val item = TasteSong("Second", "Light", 161, "abc00000002")
        val pick = TastePick(item, seed, 1)
        val previous = TasteState(seen = listOf("earlier"), round = 9)
        val next = previous.withPicks(listOf(pick))
        val result = DiscoveryResult(next, next.picks, 1, 0, 0, 0, 0)
        val prepared = previous.prepared(result, now)
        check(prepared.seen == previous.seen && prepared.round == 9L && prepared.preparedAt == now)
        val disk = decodeTaste(encodeTaste(prepared))
        check(disk == prepared)
        check(disk.opened() == next && disk.opened().opened() == next)
        val failure = result.copy(state = next.copy(retryAfter = now + 300_000), picks = emptyList(), errors = 1)
        val retained = next.prepared(failure, now)
        check(retained.picks == next.picks && retained.preparedAt == 0L && retained.retryAfter > now)
    }
}
