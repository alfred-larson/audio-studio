package studio.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okio.Buffer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Test
import java.io.IOException

class SiteSearchTest {
    private val sc = SearchSite.SOUNDCLOUD
    private val bc = SearchSite.BANDCAMP
    private fun track(site: SearchSite, id: Long) =
        SiteTrack(site, id, "Notes $id", "Artist", "https://soundcloud.com/artist/notes-$id", null, "")

    @Test fun allEightSourceCombinationsAndLocalOnlyTyping() = runBlocking {
        val calls = mutableListOf<String>()
        val lookup = SiteLookup(this, { q, offset -> calls.add("sc/$q/$offset"); SitePage(listOf(track(sc, 1))) },
            { q -> calls.add("bc/$q"); SitePage(listOf(track(bc, 1))) })
        val selected = SearchSite.entries
        check(selected.map { it.preference }.distinct().size == selected.size)
        check(SearchSite.YOUTUBE.preference == "search_youtube")
        repeat(1 shl selected.size) { mask ->
            calls.clear()
            val sites = selected.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet()
            val input = SearchInput().edit("  Kyiv #2  ")
            check(input.submitted == null && calls.isEmpty())
            lookup.submit(input.submit().submitted!!, sites)
            yield()
            check(calls.size == sites.count { it != SearchSite.YOUTUBE })
            check(("sc/Kyiv #2/0" in calls) == (sc in sites))
            check(("bc/Kyiv #2" in calls) == (bc in sites))
            val keys = lookup.attempts.map { it.reply.rows.single().key }
            check(keys.distinct().size == keys.size)
        }
        calls.clear()
        for (invalid in listOf(" ", "https://example.org/song?token=private", "wWw.example.org", "a\u0000b")) {
            lookup.submit(invalid, selected.toSet())
            yield()
            check(lookup.attempts.isEmpty() && calls.isEmpty())
        }
    }

    @Test fun aSlowProviderDoesNotBlockAnotherOrReviveAnOldSearch() = runBlocking {
        val canceled = CompletableDeferred<Unit>()
        var queries = 0
        val lookup = SiteLookup(this, { q, _ ->
            queries++
            if (q == "old") try { awaitCancellation() } finally { canceled.complete(Unit) }
            SitePage(listOf(track(sc, 9)))
        }, { SitePage(listOf(track(bc, 9))) })
        lookup.submit("old", setOf(sc, bc))
        yield()
        val previous = lookup.attempts.first()
        check(previous.reply.loading && lookup.attempts.last().reply.rows.single().site == bc)
        previous.load()
        lookup.submit("new", setOf(sc))
        yield()
        check(canceled.isCompleted && lookup.attempts.single().reply.rows.single().site == sc)
        previous.load()
        yield()
        check(queries == 2)
        lookup.clear()
        check(lookup.attempts.isEmpty())
    }

    @Test fun cancelAndRetryOnlyOneOfTwoSearches() = runBlocking {
        var calls = 0
        val lookup = SiteLookup(this, { _, _ ->
            if (++calls == 1) awaitCancellation()
            SitePage(listOf(track(sc, 3)))
        }, { SitePage(listOf(track(bc, 5))) })
        lookup.submit("winter", setOf(sc, bc))
        yield()
        val (slow, ready) = lookup.attempts
        slow.cancel()
        check(slow.reply.issue == SiteIssue.CANCELED && !slow.reply.loading)
        check(ready.reply.rows.single().id == 5L)
        slow.load()
        yield()
        check(slow.reply.issue == null && slow.reply.rows.single().id == 3L)
        check(ready.reply.rows.single().id == 5L)
    }

    @Test fun replacingAQueryDuringBackoffCancelsItsRetry() = runBlocking {
        val terms = mutableListOf<String>()
        val lookup = SiteLookup(this, { q, _ ->
            terms += q
            if (q == "first") throw IOException("connection reset")
            SitePage(listOf(track(sc, 3)))
        })
        lookup.submit("first", setOf(sc))
        yield()
        check(lookup.attempts.single().reply.loading)
        lookup.submit("second", setOf(sc))
        yield()
        check(terms == listOf("first", "second"))
        check(lookup.attempts.single().reply.rows.single().id == 3L)
    }

    @Test fun aTimedOutPageRetriesWithoutAnotherTap() = runBlocking {
        var calls = 0
        val lookup = SiteLookup(this, { _, _ ->
            if (++calls == 1) awaitCancellation()
            SitePage(listOf(track(sc, 6)))
        }, { SitePage(emptyList()) }, timeoutMs = 50L)
        lookup.submit("rain", setOf(sc, bc))
        val attempt = lookup.attempts.first()
        withTimeout(3_000L) { while (attempt.reply.loading) yield() }
        check(calls == 2 && attempt.reply.rows.size == 1 && attempt.reply.issue == null)
        check(lookup.attempts.last().reply.issue == null)
    }

    @Test fun pagingRetainsRowsOnFailureAndStopsOnOverlappingPages() = runBlocking {
        val calls = mutableListOf<Int>()
        val lookup = SiteLookup(this, { _, offset ->
            calls.add(offset)
            when (calls.size) {
                1 -> SitePage(listOf(track(sc, 1), track(sc, 2)), 2)
                2, 3 -> throw IOException("network unavailable")
                else -> SitePage(listOf(track(sc, 2), track(sc, 3)), offset + 2)
            }
        })
        lookup.submit("notes", setOf(sc))
        yield()
        val attempt = lookup.attempts.single()
        attempt.load()
        attempt.load()
        withTimeout(3_000L) { while (attempt.reply.loading) yield() }
        check(attempt.reply.issue == SiteIssue.FAILED && attempt.reply.rows.size == 2)
        attempt.load()
        yield()
        check(attempt.reply.issue == null && attempt.reply.rows.map { it.id } == listOf(1L, 2L, 3L))
        attempt.load()
        yield()
        check(attempt.reply.next == null)
        attempt.load()
        yield()
        check(calls == listOf(0, 2, 2, 2, 4))
    }

    @Test fun soundCloudUsesThePublicPageAndThumbnailOnly() {
        val first = JSONObject("""{
            "id": "41", "title": "Notes", "uploader": "Artist", "duration": 62.78, "timestamp": 1704067200,
            "webpage_url": "https://soundcloud.com/artist/notes?source=search#cover",
            "url": "https://api.soundcloud.com/tracks/41",
            "thumbnails": [{"url":"https://i1.sndcdn.com/small.jpg"},{"url":"https://i1.sndcdn.com/big.jpg"}]
        }""")
        val entries = JSONArray().put(first).put(first)
        fun page() = soundCloudPage(JSONObject().put("entries", entries), 20)
        val track = page().tracks.single()
        check(track.page == "https://soundcloud.com/artist/notes" && track.artist == "Artist")
        check(track.detail == "1:03  ·  01.01.2024" && track.artwork == "https://i1.sndcdn.com/big.jpg")
        check(page().nextOffset == null)
        for (n in 3..SOUNDCLOUD_PAGE_SIZE) entries.put(JSONObject(first.toString()).put("id", n))
        check(page().nextOffset == 40)
        val invalid = JSONObject(first.toString()).put("webpage_url", "https://api.soundcloud.com/tracks/41")
        check(soundCloudPage(JSONObject().put("entries", JSONArray().put(invalid)), 0).tracks.isEmpty())
    }

    @Test fun bandcampSendsOnlyASearchTermAndTrackFilters() {
        val query = "Звук \"мрія\" 🎧"
        val request = BandcampSearch.request(query)
        check(request.url.host == "bandcamp.com" && request.url.isHttps && request.method == "POST")
        check(request.url.query == null && request.header("Authorization") == null && request.header("Cookie") == null)
        val buf = Buffer()
        request.body!!.writeTo(buf)
        val body = JSONObject(buf.readUtf8())
        check(body.getString("search_text") == query && body.getString("search_filter") == "t")
        check(body.getBoolean("full_page") && body.isNull("fan_id") && body.length() == 4)
    }

    @Test fun bandcampRejectsAlbumsAndUntrustedLinks() {
        val track = JSONObject("""{
            "type":"t","id":4294967294,"band_id":107,"name":"Notes","band_name":"Band","album_name":"Winter",
            "item_url_path":"https://band.bandcamp.com/track/notes?src=test",
            "img":"https://f4.bcbits.com/img/00003.jpg"
        }""")
        val rows = JSONArray().put(track).put(track).put(JSONObject(track.toString()).put("type", "a").put("id", 1))
        fun page() = bandcampPage(JSONObject().put("auto", JSONObject().put("results", rows)))
        for ((i, address) in listOf("http://x.bandcamp.com/track/test", "https://bandcamp.com.example.org/track/t",
            "https://evilbandcamp.com/track/t", "https://a@b.bandcamp.com/track/t", "https://b.bandcamp.com/album/x",
            "intent://artist/track/x", "https://x.bandcamp.com:8080/track/x").withIndex()) {
            rows.put(JSONObject(track.toString()).put("id", 20 + i).put("item_url_path", address))
        }
        val result = page().tracks.single()
        check(result.id == 4294967294L && result.title == "Notes" && result.detail == "Winter")
        check(result.extractorSource() == "studio-bc:107:4294967294")
        check(result.page == "https://band.bandcamp.com/track/notes" && result.artwork != null)
        check(page().nextOffset == null)
        track.put("img", "https://cdn.example.org/id")
        check(page().tracks.single().artwork == null)
        track.put("art_id", 8419)
        check(page().tracks.single().artwork == "https://f4.bcbits.com/img/a0000008419_7.jpg")
        check(runCatching { bandcampPage(JSONObject()) }.exceptionOrNull() is JSONException)
        check(bandcampPage(JSONObject("""{"auto":{"results":[]}}""")).tracks.isEmpty())
    }
}
