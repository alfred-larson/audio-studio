package studio.audio

import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.random.Random

class DiscoveryBalanceTest {
    private val now = 15 * DISCOVERY_DAY

    private fun song(id: Int, artist: Int = id) =
        TasteSong("Artist $artist", "Track $id", 144, "a" + id.toString().padStart(10, '0'))

    private fun library(size: Int) = List(size) {
        TasteSeed(song(it), recent = if (it < 40) it else -1)
    }

    private fun radio(seed: TasteSong) = TasteRadio(seed,
        List(40) { song(1000 + seed.id.drop(1).toInt() * 100 + it) }, now)

    @Test fun recentPlaysLeaveRoomForTheWholeLibrary() {
        val songs = library(200)
        val profile = TasteProfile(songs, TasteState())
        val plans = List(100) { profile.plan(now, Random(it), 14).take(6) }
        val picks = plans.flatten()
        val latest = songs.take(8).map { it.song }.toSet()
        val history = songs.take(40).map { it.song }.toSet()
        val early = picks.count { it in latest }
        val older = picks.count { it !in history }
        println("600 lookups: latest eight=$early, outside history=$older, artists=${picks.distinctBy { it.author }.size}")
        check(plans.all { it.size == 6 && it.distinctBy { s -> s.author }.size == 6 })
        check(early in 1..160 && older > 300)
        check(picks.distinctBy { it.author }.size > 150)
    }

    @Test fun favoritesAndExplicitVotesStillMatterWhenTheLibraryIsLarge() {
        val songs = library(300).toMutableList()
        songs[215] = songs[215].copy(liked = true)
        val favorite = songs[215].song
        val voted = song(555)
        repeat(10) {
            val plan = TasteProfile(songs, TasteState().vote(voted, 1)).plan(now, Random(it), 6)
            check(plan.first() == voted && favorite in plan)
            check(plan.any { item -> item in songs.drop(40).map { it.song } && item != favorite })
        }
    }

    @Test fun cachedRecentQueuesDoNotPreventOlderTracksFromBeingExplored() = runBlocking {
        val saved = library(120)
        val staleMix = TasteState(radios = saved.take(6).map { radio(it.song) }, round = 1)
        val result = discover(saved, staleMix, now, variation = 1) { radio(it) }
        val older = saved.drop(40).map { it.song }.toSet()
        check(result.tried in 1..3)
        check(result.picks.take(10).any { it.reason in older })
        check(result.picks.size == 50)
        val offline = discover(saved, staleMix, now, 1, loadLimit = 0) { error("Offline") }
        check(offline.picks.isNotEmpty())
    }

    @Test fun anArtistWithManyRecentSongsDoesNotCrowdOutOtherArtists() {
        val hot = List(30) { TasteSeed(song(it, 1), recent = it) }
        val other = library(50).drop(40)
        val profile = TasteProfile(hot + other, TasteState())
        val planned = profile.plan(now, Random(45), 12)
        check(planned.take(11).map { it.author }.toSet().size == 11)
        check(planned.toSet().size == 12)
        val picks = profile.rank((hot + other).map { radio(it.song) }, 50, Random(45))
        val repeated = picks.count { it.reason.author == hot.first().song.author }
        println("Dominant artist supplied $repeated of 50 picks")
        check(picks.size == 50 && repeated <= 14)
    }

    @Test fun aCacheBuiltFromOneAlbumRecoversEvenAfterItLeavesRecentHistory() = runBlocking {
        val album = List(25) { TasteSeed(song(it, 1), recent = it) }
        val others = library(53).drop(40)
        val saved = album + others
        val cache = TasteState(radios = album.drop(9).take(6).map { radio(it.song) }, round = 1)
        val misses = others.associate { it.song.key to now }
        for (blocked in listOf(cache.copy(misses = misses), cache.copy(retryAfter = now + 5_000))) {
            val result = discover(saved, blocked, now, variation = 33) { error("Unexpected network request") }
            check(result.tried == 0 && result.picks.isNotEmpty())
        }
        for (seed in 0L..9L) {
            val result = discover(saved, cache, now, variation = seed) { radio(it) }
            check(result.tried == 2 && result.added == 2)
            check(result.state.radios.take(2).all { it.seed.author != album.first().song.author })
            check(result.picks.take(10).any { it.reason.author != album.first().song.author })
        }
    }

    @Test fun localFilesWithoutServiceIdsAreBalancedOnEachSource() = runBlocking {
        val saved = tasteInputs(List(150) { index ->
            TasteInput("Item $index", "Artist $index", "Title $index", 155, recent = if (index < 40) index else -1)
        })
        check(saved.size == 150 && saved.all { it.song.id.isEmpty() })
        val recent = saved.take(8).map { it.song.key }.toSet()
        val older = saved.drop(40).map { it.song.key }.toSet()
        for (site in SearchSite.entries) {
            val requested = mutableListOf<String>()
            val result = discover(saved, TasteState(), now, 12L, site = site) {
                requested += it.key
                null
            }
            check(result.tried == if (site == SearchSite.YOUTUBE) 6 else 4)
            check(requested.count { it in recent } <= 1)
            check(requested.count { it in older } >= 2)
        }
    }
}
