package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class SiteDiscoveryTest {
    private val sc = SearchSite.SOUNDCLOUD
    private val bc = SearchSite.BANDCAMP
    private val now = 1_800_000_000_000L

    private fun track(site: SearchSite = sc, id: Long = 1L, artist: String = "Arc One", title: String = "Night Garden") =
        if (site == sc) SiteTrack(sc, id, title, artist, "https://soundcloud.com/arc/track-$id",
            "https://i1.sndcdn.com/art-$id.jpg", "2:05", 125)
        else SiteTrack(bc, id, title, artist, "https://arc.bandcamp.com/track/garden-$id",
            "https://f4.bcbits.com/art-$id.jpg", "2:05", 125, 29L)

    @Test fun overviewAvoidsShowingTheSameRecordingTwiceWhileKeepingNativeListsIntact() {
        val seed = track(bc).recommendation()
        val cloud = track(id = 3, title = "Take_04 >_<").recommendation()
        check(cloud.title == "Take_04 >_<")
        val duplicate = track(bc, 89, title = cloud.title).recommendation()
        val picks = (listOf(duplicate) + (4L..7L).map { track(bc, it, title = "Spring $it").recommendation() })
            .map { TastePick(it, seed, 1) }
        check(previewPicks(picks, setOf(cloud.key), 3) == picks.subList(1, 4))
        check(previewPicks(picks, picks.map { it.song.key }.toSet(), 3) == picks.take(3))
        check(picks.first().song == duplicate && picks.size == 5)
        val banner = track(title = "Arc One - Night Garden OUT NOW ON SPOTIFY!!").recommendation()
        check(banner.title == "Night Garden")
    }

    @Test fun siteNamespacesDoNotMixOrLeakPlaybackLinks() {
        val cloud = track().recommendation()
        val band = track(bc).recommendation()
        check(cloud.id != band.id && cloud.key == band.key)
        check(cloud.online().site == sc && band.online().site == bc)
        check((band.online() as SiteTrack).extractorSource() == "studio-bc:29:1")
        val item = track(id = 9, artist = "Second", title = "Spring Dawn").copy(needsSupport = true).recommendation()
        val pick = TastePick(item, cloud, 2)
        val state = TasteState(radios = listOf(TasteRadio(cloud, listOf(item), now)))
            .withPicks(listOf(pick)).vote(item, 1)
        val encoded = encodeTaste(state)
        check(decodeTaste(encoded, sc) == state)
        for (site in listOf(bc, SearchSite.YOUTUBE)) {
            val foreign = decodeTaste(encoded, site)
            check(foreign.picks.isEmpty() && foreign.positive.isEmpty() && foreign.radios.isEmpty())
        }
        val forged = encoded.replace("soundcloud.com", "soundcloud.com.invalid")
        check(decodeTaste(forged, sc).picks.isEmpty())
        check(CatalogOrigin("SOUNDCLOUD/58", "https://soundcloud.com/u/t?secret=hidden#x")
            .listing("Any", "Name", 120)?.page == "https://soundcloud.com/u/t")
        check(CatalogOrigin("SOUNDCLOUD/58", "https://soundcloud.com/u/t/s-private").listing("", "", 0) == null)
        check(CatalogOrigin("BANDCAMP/58", "https://arc.bandcamp.com/track/t").listing("", "", 0) == null)
        check(CatalogOrigin("BANDCAMP/58", "https://arc.bandcamp.com/album/t", 5).listing("", "", 0) == null)
        check(CatalogOrigin("SOUNDCLOUD/58", "file:///private/track").listing("", "", 0) == null)
        val yt = TasteSong("Arc", "Forest Air", 132, "aaaaaaaaaa1")
        val legacy = TasteState().withPicks(listOf(TastePick(yt, yt, 1)))
        val oldJson = JSONObject(encodeTaste(legacy)).apply { remove("preparedAt") }
        check(decodeTaste(oldJson.toString()) == legacy)
        check(yt.online().key == yt.id && yt.online().site == SearchSite.YOUTUBE)
    }

    @Test fun originalPublicIdentitySurvivesOnlyLocalOnlineImports() {
        val origin = track(bc).origin()
        val local = LibraryTrack("content://media/external/audio/media/9", "Arc One - Night Garden.mp3",
            "Music", online = true, artist = "Arc One", tagTitle = "Night Garden", seconds = 125, catalogOrigin = origin)
        val restored = decodeTracks(encodeTracks(listOf(local))).single()
        check(restored.catalogOrigin == origin)
        val seed = discoveryLibrary(MusicBook(tracks = listOf(restored)), ListeningHistory(), emptyList()).single()
        check(seed.forCatalog(bc).song.id == origin.key)
        check(seed.forCatalog(sc).song.listing == null && seed.forCatalog(SearchSite.YOUTUBE).song.id.isEmpty())
        check(decodeTracks(encodeTracks(listOf(local.copy(online = false)))).single().catalogOrigin == null)
    }

    @Test fun originalMatchesOutrankCoversAndConflictingLengths() {
        val seed = TasteSong("Arc One", "Night Garden", 125)
        val original = track()
        val snippet = original.copy(duration = 30, previewOnly = true)
        val cover = track(id = 2, artist = "Other", title = "Arc One - Night Garden (Drum Cover)")
        val other = listOf(cover, original.copy(id = 3, artist = "Someone"),
            original.copy(id = 4, duration = 260), track(bc), original.copy(id = 5, title = "Night Garden (Remix)"))
        check(matchListing(seed, sc, other) == null)
        check(matchListing(seed, sc, other + snippet)?.id == original.id)
        check(matchListing(seed, sc, listOf(snippet, original.copy(id = 7)))?.id == 7L)
        check(matchListing(seed, bc, other)?.site == bc)
    }

    @Test fun cloudBatchesPairByIdentityAndSkipExistingAnchors() = runBlocking {
        val a = track(id = 4)
        val b = track(id = 5, artist = "Waves", title = "Break Away")
        val c = track(id = 6, artist = "Sails", title = "Lake")
        val first = a.recommendation()
        val second = TasteSong(b.artist, b.title, b.duration)
        val third = TasteSong(c.artist, c.title, c.duration)
        val missing = TasteSong("Other", "Echo", 155)
        val newSong = track(id = 55, artist = "Glass", title = "Shards")
        var queries = 0
        var lists = 0
        val provider = SoundCloudRadio(now, { terms ->
            queries++
            check(terms.all { it in setOf(second.query, third.query, missing.query) })
            mapOf(third.query to listOf(c), second.query to listOf(b), missing.query to emptyList())
        }, { ids ->
            lists++
            check(ids.all { it in setOf(a.id, b.id, c.id) })
            mapOf(c.id to emptyList(), b.id to listOf(a), a.id to listOf(
                newSong.copy(previewOnly = true, id = 2), newSong, newSong, a, track(bc)))
        })
        val raw = provider.loadAll(listOf(first, second, missing, third))
        check(raw[0]!!.tracks.single().id == newSong.key)
        check(raw[1]!!.seed.id == b.key && raw[1]!!.tracks.single() == first)
        check(raw[2] == null && raw[3] == null)
        check(queries == 1 && lists == 1)
        val result = discover(listOf(first, second, missing, third).map { TasteSeed(it) },
            TasteState(), now, 45, site = sc, fetch = provider)
        check(result.tried == 4 && queries == 3 && lists == 3 && result.unmatched == 2)
        check(result.picks.single().song.id == newSong.key)
        check(result.picks.single().reason.id == first.id)
        check(result.state.radios.all { it.seed.listing?.site == sc })
    }

    @Test fun onlyTheSlowPairRepeatsOnce() = runBlocking {
        val seeds = (1L..4L).map { TasteSeed(track(id = it, artist = "Band $it", title = "Record $it").recommendation()) }
        var calls = 0
        val radio = SoundCloudRadio(now, { error("Existing IDs do not require a query") }, { ids ->
            check(ids.size == 2)
            if (calls++ == 0) throw IOException("temporary")
            ids.associateWith { listOf(track(id = it + 20, artist = "New $it", title = "New song $it")) }
        })
        val result = discover(seeds, TasteState(), now, site = sc, fetch = radio)
        check(calls == 3 && result.errors == 0 && result.added == 4 && result.picks.size == 4)
        check(result.state.misses.isEmpty())
    }

    @Test fun aRetryReusesResolvedIdsAndNeverReplaysTheSearch() = runBlocking {
        val seed = TasteSong("Arc One", "Night Garden", 125)
        var searches = 0
        var related = 0
        val provider = SoundCloudRadio(now, { terms ->
            searches++
            mapOf(terms.single() to listOf(track()))
        }, { ids ->
            if (++related == 1) throw IOException("HTTP Error 502")
            mapOf(ids.single() to listOf(track(id = 9, artist = "Second", title = "Planet")))
        })
        check(provider.load(seed)?.tracks?.single()?.id == track(id = 9).key)
        check(searches == 1 && related == 2)
    }

    @Test fun aRefusalOrEmptyListNeverTriggersMoreRequests() = runBlocking {
        for (status in listOf(400, 401, 403, 404, 429)) {
            var calls = 0
            val error = runCatching { soundCloudRequest<Unit> {
                ++calls
                throw IOException("HTTP Error $status: hidden")
            } }.exceptionOrNull()
            check(calls == 1 && error is DiscoveryHttpError && error.code == status)
        }
        var calls = 0
        val rows = soundCloudRequest { calls++; emptyList<String>() }
        check(calls == 1 && rows.isEmpty())
    }

    @Test fun cloudBackoffDoesNotBlockAnotherProviderAndCancellationIsNotAMiss() = runBlocking {
        val seed = TasteSeed(TasteSong("Arc One", "Night Garden", 125))
        val denied = SoundCloudRadio(now, { throw IOException("HTTP Error 429: wait") }, { error("unexpected") })
        val result = discover(listOf(seed), TasteState(), now, site = sc, fetch = denied)
        check(result.limited && result.errors == 1 && result.state.misses.isEmpty())
        val deferred = discover(listOf(seed), result.state, now + 100, site = sc) { error("cooldown") }
        check(deferred.tried == 0)
        val other = discover(listOf(seed), TasteState(), now + 100, site = bc) { null }
        check(!other.limited && other.tried == 1)
        val cancel = SoundCloudRadio(now, { throw CancellationException() }, { error("unexpected") })
        val failure = runCatching { discover(listOf(seed), TasteState(), now, site = sc, fetch = cancel) }
        check(failure.exceptionOrNull() is CancellationException)
    }

    @Test fun interleavedNewUploadsNeedEvidenceButOlderNicheTracksDoNot() {
        val rows = JSONArray()
        repeat(10) { i ->
            val days = if (i <= 1) 3 else 400
            val song = track(id = 100L + i, artist = "Band $i", title = "Scene $i")
            rows.put(JSONObject().put("id", song.id).put("title", song.title).put("uploader", song.artist)
                .put("duration", song.duration).put("webpage_url", song.page)
                .put("timestamp", (now - DISCOVERY_DAY * days) / 1000)
                .put("view_count", if (i == 0 || i == 2) 12 else 50_000))
        }
        val data = JSONObject().put("entries", rows)
        check(soundCloudPage(data, 0).tracks.none { it.needsSupport })
        val related = soundCloudRelated(data, now)
        check(related.filter { it.needsSupport }.single() == related.first())
        val seed = track().recommendation()
        val second = track(id = 96, artist = "Second Voice", title = "Winter").recommendation()
        val first = TasteRadio(seed, related.map { it.recommendation() }, now)
        val other = TasteRadio(second, listOf(first.tracks.first()), now)
        val profile = TasteProfile(listOf(TasteSeed(seed), TasteSeed(second)), TasteState())
        val a = profile.rank(listOf(first), 10, Random(0))
        check(a.none { it.song.id == related.first().key })
        check(a.any { it.song.id == related[2].key })
        val b = profile.rank(listOf(first, other), 10, Random(0))
        check(b.any { it.song.id == related.first().key && it.sources == 2 })
    }

    @Test fun anotherSelectedCatalogueCanConfirmASongWithoutMixingLinksOrQueries() = runBlocking {
        val seed = track().recommendation()
        val candidate = track(id = 3, artist = "Second", title = "Beacon").copy(needsSupport = true)
        val primary = TasteRadio(seed, listOf(candidate.recommendation()), now)
        val peer = TasteRadio(track(bc).recommendation(),
            listOf(track(bc, 70, candidate.artist, candidate.title).recommendation()), now)
        val saved = listOf(TasteSeed(seed))
        val cache = TasteState(radios = listOf(primary))
        suspend fun rank(vararg context: TasteRadio) =
            discover(saved, cache, now, loadLimit = 0, site = sc, peers = context.toList()) {
                error("Peer metadata never starts a request")
            }
        check(rank().picks.isEmpty())
        check(rank(primary).picks.isEmpty())
        check(rank(peer.copy(collected = now - DISCOVERY_EXPIRE - 1)).picks.isEmpty())
        check(rank(peer.copy(seed = peer.seed.copy(title = "Removed"))).picks.isEmpty())
        val match = rank(peer)
        check(match.picks.single().song.online() == candidate)
        check("bandcamp.com" !in encodeTaste(match.state))
    }

    @Test fun bandcampCardsIgnoreNewsUnrelatedEditorialsAndWrongAlbumIds() {
        val seed = track(bc)
        fun card(id: Int, slot: String = "cc", feature: Int = 75) =
            """<li class="recommended-album footer-$slot" data-from="footer-$slot-1" data-artistid="23"
                data-albumid="$id" data-trackid="$feature"></li>"""
        val metadata = """{"item_type":"track","id":1,"current":{"album_id":12},"trackinfo":[{"track_id":1,"duration":125.4}]}"""
        val page = """<script data-tralbum="${metadata.replace("\"", "&quot;")}"></script>
            ${card(8)}<div id="recommendations_container">${card(9, "nn")}${card(10, "aotd")}${card(11, "bcw")}
            ${card(12)}${card(13, feature = 1)}${card(14)}${card(14)}${card(-15)}</div>"""
        val links = bandcampLinks(page, seed)
        check(links.seconds == 125 && links.albums == listOf(RelatedRelease(23, 14, 75)))
        check(runCatching { bandcampLinks(page, seed.copy(id = 8)) }.exceptionOrNull() is IOException)
        check(bandcampLinks(page.substringBefore("<div"), seed).albums.isEmpty())
    }

    @Test fun bandcampKeepsTheFeaturedPlayableTrackFirstAndNoTemporaryLinks() {
        fun row(id: Int) = JSONObject().put("track_id", id).put("title", "Skyline $id")
            .put("band_name", "North").put("band_id", 23).put("album_id", 14)
            .put("track_url", "https://north.bandcamp.com/track/skyline-$id?ref=discard")
            .put("duration", 135).put("is_streamable", true)
            .put("streaming_url", JSONObject().put("mp3-128", "https://t4.bcbits.com/temp?sig=discard"))
        val songs = JSONArray().put(row(56)).put(row(75).put("duration", 200)).put(row(66).put("band_id", 12))
            .put(row(93).put("is_streamable", false)).put(row(65).put("album_id", 24))
            .put(row(90).put("track_url", "https://other.invalid/track/x"))
        val json = JSONObject().put("id", 14).put("type", "a").put("band", JSONObject().put("band_id", 23))
            .put("tracks", songs).put("art_id", 1234567)
        val album = RelatedRelease(23, 14, 75)
        val list = bandcampSongs(album, json, 135)
        check(list.map { it.id } == listOf("BANDCAMP/75", "BANDCAMP/56"))
        check(bandcampSongs(album.copy(band = 30), json, 135).isEmpty())
        val page = encodeTaste(TasteState().withPicks(listOf(TastePick(list[0], list[1], 1))))
        check("discard" !in page && "https://t4.bcbits.com/" !in page)
        check(decodeTaste(page, bc).picks.single().song.online() == list[0].online())
    }
}
