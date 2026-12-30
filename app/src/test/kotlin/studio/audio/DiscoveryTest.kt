package studio.audio

import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

private fun sample(n: Int, artist: String = "Band $n", title: String = "Title $n", length: Int = 95 + n%150) =
    TasteSong(artist, title, length, "f" + n.toString().padStart(10,'0'))

private fun radio(index: Int, size: Int = 50): TasteRadio {
    return TasteRadio(sample(index), List(size) { sample(10000 + index*100 + it) }, 100000L)
}

private fun nameChecks() {
    val parsed = tasteInputs(listOf(
        TasteInput("Artist One_-_Green_Day_(example.net).mp3"),
        TasteInput("Artist One — Green Day (Official Audio) - edited.m4a", seconds = 112, recent = 2),
        TasteInput("Green Day - Artist One.wav", "Artist One - Topic", liked = true, recent = 7),
        TasteInput("Title B - Artist Two.mp3"), TasteInput("Title C - Artist Two.mp3"),
        TasteInput("Track 7", "Band", "Band - Track 7"),
        TasteInput("Various", "Фон", "Жёлтый день (официальный клип)"),
        TasteInput("third.mp3", "Composer", "Scene (OST)")
    ))
    val a = parsed.single { it.song.author == "artistone" }
    check(a.song.title == "Green Day" && a.song.seconds == 112 && a.liked && a.recent == 2) { parsed.toString() }
    check(parsed.count { it.song.author == "artisttwo" } == 2)
    check(parsed.single { it.song.artist == "Band" }.song.title == "Track 7")
    check(tasteKey("Ёж. — ЖЁЛТЫЙ ") == tasteKey("еж желтый"))
    check(tasteKey("Holo!") == tasteKey("holo"))
    check(TasteSong("Band","Bailando").key == TasteSong("Band","Bailando (radio version)").key)
    check(TasteSong("Group","Волна (КАВЕР)").base == tasteKey("Волна"))
    check(TasteSong("Band","Looping the Rooms").base == "loopingtherooms")
    check(!TasteSong("Guest","Unknown",5).canQuery)
    val raw = listOf("https://example.net/a/Guest - Name.m4a", "file:///Artist - Test.mp3",
        "Voice - Recording 2024.mp3", "ДИКТОФОН - Беседа", "username@host - words", "987654321 - Contact",
        "Вчера - запись", "content://server/Private - Name.mp3", "No metadata.mp3", "Artist - token=abc")
    check(tasteInputs(raw.map { TasteInput(it) }).none { it.song.canQuery })
    check(!sample(9, title = "Guitar Tutorial").asCandidate)
    check(!sample(9, title = "Making It (Sped Up)").asCandidate)
    check(!sample(9, artist = "Name (Slowed)").asCandidate)
    check(!sample(9, title = "КАРАОКЕ !!!").asCandidate)
    check(!sample(9, title = "subtle", length = 4000).asCandidate)
    check(!sample(9).copy(id = "../bad").asCandidate)
    val track = TasteSong("Solar Band","Here We Go", 156)
    val correct = track.copy(id = sample(10).id, seconds = 155)
    val fake = sample(11, "Another Band", "Here We Go", 155)
    val long = correct.copy(id = sample(12).id, seconds = 191)
    check(matchingVideo(track,listOf(fake, long, correct)) == correct)
    check(matchingVideo(track, listOf(fake, long)) == null)
    val reverse = sample(12, "Here We Go", "Solar Band", 156)
    check(matchingVideo(track, listOf(reverse)) == reverse)
    check(youtubeMusicSong("Uploader", "Solar Band — Here We Go", 155, sample(10).id, false) == correct)
    val titleOnly = TasteSeed(TasteSong("", "Here We Go", 156))
    val library = listOf(TasteSeed(TasteSong("Solar Band", "Earlier")), titleOnly)
    val mix = TasteRadio(sample(0), listOf(long,correct), 100)
    check(recoverArtists(library,listOf(mix)).last().song == correct)
    check(recoverArtists(library,listOf(mix.copy(tracks = listOf(fake,correct)))).last() == titleOnly)
    check(recoverArtists(library,listOf(mix.copy(tracks = listOf(long)))).last() == titleOnly)
    println("Names, tagged and reversed pairs, duration, punctuation, ambiguous titles, privacy OK")
}
private fun catalogJson(key: String, data: JSONObject): String {
    val tree = JSONObject().put("tabs", JSONArray().put(JSONObject().put("tabRenderer",
        JSONObject().put("content", data))))
    if (key == "search") return JSONObject().put("contents", JSONObject()
        .put("tabbedSearchResultsRenderer", tree)).toString()
    return JSONObject().put("contents", JSONObject().put("singleColumnMusicWatchNextResultsRenderer",
        JSONObject().put("tabbedRenderer", JSONObject().put("watchNextTabbedResultsRenderer", tree)))).toString()
}

private fun textRun(text: String) = JSONObject().put("runs", JSONArray().put(JSONObject().put("text", text)))

private suspend fun metadataChecks() {
    val seed = sample(33)
    val suggestion = sample(34)
    val card = JSONObject().put("title", textRun(seed.title)).put("subtitle", textRun(seed.artist))
        .put("onTap", JSONObject().put("watchEndpoint", JSONObject().put("videoId", seed.id)))
    val search = catalogJson("search", JSONObject().put("sectionListRenderer", JSONObject().put("contents",
        JSONArray().put(JSONObject().put("musicCardShelfRenderer", card)))))
    val row = JSONObject().put("playlistPanelVideoRenderer", JSONObject().put("videoId", suggestion.id)
        .put("title", textRun(suggestion.title)).put("shortBylineText", textRun(suggestion.artist))
        .put("lengthText", textRun("2:09")))
    val queue = catalogJson("next", JSONObject().put("musicQueueRenderer",
        JSONObject().put("content", JSONObject().put("playlistPanelRenderer",
            JSONObject().put("contents", JSONArray().put(row).put(row).put(JSONObject()))))))
    check(discoveryQueue(JSONObject(queue)) == listOf(suggestion))
    check(discoverySearch(JSONObject()).isEmpty() && discoveryQueue(JSONObject()).isEmpty())
    val calls = mutableListOf<String>()
    val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        check(req.url.host == "music.youtube.com" && req.isHttps)
        check(req.header("Cookie") == null && req.header("Authorization") == null)
        check(req.url.queryParameter("key") == null && !req.url.queryParameter("fields").isNullOrEmpty())
        val action = req.url.pathSegments.last()
        val out = Buffer()
        req.body!!.writeTo(out)
        val payload = JSONObject(out.readUtf8())
        val response = when (action) {
            "search" -> {
                check(payload.length() == 2 && payload.getString("query") == seed.query)
                search
            }
            "next" -> {
                check(payload.getString("videoId") == seed.id && payload.getString("playlistId") == "RDAMVM" + seed.id)
                check(!payload.has("query"))
                queue
            }
            else -> error("Unexpected request")
        }
        calls.add(action)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(response.toResponseBody("application/json".toMediaType())).build()
    }.build()
    val api = YoutubeMusicMetadata(http)
    try {
        check(api.find(TasteSong("", "Private")) == null && calls.isEmpty())
        val result = checkNotNull(api.radio(seed.copy(id=""), 155))
        check(result.tracks == listOf(suggestion) && result.seed == seed)
        check(api.radio(seed, 156)?.tracks == result.tracks)
        check(calls == listOf("search","next","next"))
        check(runCatching { api.related("bad") }.isFailure && calls.size == 3)
    } finally { api.close() }
    println("Metadata-only request bodies, ID reuse, queue parsing and duplicate rows OK")
}

private fun rankingChecks() {
    val radios = (0 until 16).map { i ->
        val sharedTail = sample(900)
        val tracks = radio(i).tracks.toMutableList()
        tracks[0] = sample(1)
        tracks[1] = sample(9000 + i, "Band 1", "Title 1 (Radio Edit)")
        tracks[2] = sample(4387, "Wrong", "Program interview")
        tracks[3] = sample(3, title = "Reupload")
        tracks[4] = sample(995 + i, "Clouds $i", "Fresh $i")
        tracks[39] = sharedTail
        TasteRadio(sample(i), tracks, 100000L)
    }
    val saved = radios.map { TasteSeed(it.seed) }
    val base = TasteState(radios = radios)
    val rejected = radios[0].tracks[4]
    val state = base.vote(rejected,-1)
    val profile = TasteProfile(saved,state)
    val picks = profile.rank(radios, 50, Random(45))
    check(picks.size == 50 && picks.map { it.song.id }.distinct().size == 50)
    check(picks.none { it.song.id == sample(900).id || it.song.id == rejected.id || it.song.key == sample(1).key })
    check(picks.all { it.song.asCandidate && !profile.owns(it.song) && it.reason in radios.map { r->r.seed } })
    check(picks.take(10).map { it.reason.author }.distinct().size >= 8)
    check(profile.rank(radios, 50, Random(45)) == picks)
    val after = state.withPicks(picks)
    val page = TasteProfile(saved,after).rank(radios,50,Random(45))
    check(page.size == 50 && page.none { item -> picks.any { it.song.key == item.song.key } })
    val target = page[1].song
    val yes = after.vote(target,1)
    check(yes.liked(target) && !yes.hidden(target))
    check(TasteProfile(saved,yes).plan(100001,Random(2),1).single() == target)
    check(yes.vote(target,-1).hidden(target) && !yes.vote(target,-1).liked(target))
    check(yes.vote(target,0) == after)
    val familiar = yes.vote(target, ALREADY_KNOWN)
    check(familiar.alreadyKnown(target) && familiar.hidden(target) && !familiar.liked(target))
    check(familiar.negative == after.negative && familiar.positive == after.positive)
    check(familiar.vote(target,0) == after)
    val clean = decodeTaste(encodeTaste(familiar))
    check(clean.known == familiar.known && clean.alreadyKnown(target))
    check(TasteProfile(saved,clean).rank(radios,50,Random(45)).none { it.song.id == target.id })
    check(!clean.vote(target,1).alreadyKnown(target))
    check(!clean.vote(target,-1).alreadyKnown(target))
    check(decodeTaste(encodeTaste(yes)) == yes.copy(radios = yes.radios.map { r -> r.copy(tracks=r.tracks.filter { it.asCandidate }) }))
    check(decodeTaste("no json") == TasteState() && decodeTaste("""{"v":15}""") == TasteState())
    val invalid = JSONObject(encodeTaste(yes))
    invalid.getJSONArray("picks").getJSONArray(0).getJSONArray(0).put(3,"bad?private")
    check(decodeTaste(invalid.toString()).picks.size == picks.size-1)
    val priorities = listOf(TasteSeed(sample(6)), TasteSeed(sample(7), recent=0),
        TasteSeed(sample(8), liked=true, recent=2))
    check(TasteProfile(priorities,TasteState()).plan(1,Random(1),2).first().id == sample(8).id)
    val same = radio(33).tracks.subList(0, 15)
    val split = (0..5).map { i -> radio(i).copy(tracks=same+radio(i).tracks.drop(15)) } + radios.takeLast(4)
    val groups = DiscoveryVariety(split)
    check(split.take(6).map { groups.group(it.seed) }.distinct().size == 1)
    check(split.takeLast(4).map { groups.group(it.seed) }.distinct().size == 4)
    val balanced = TasteProfile(saved,TasteState()).rank(split,25,Random(62))
    check(balanced.take(5).map { groups.group(it.reason) }.distinct().size >= 4)
    println("Diversity, duplicate titles, history, explicit votes, artist rotation and state recovery OK")
}
private suspend fun sessionChecks() {
    val now = 100000L
    val inputs = (0 until 24).map { TasteSeed(sample(it)) }
    val calls = AtomicInteger()
    val inflight = AtomicInteger()
    val maximum = AtomicInteger()
    val initial = discover(inputs, TasteState(), now, 45, 50) { seed ->
        calls.incrementAndGet()
        maximum.accumulateAndGet(inflight.incrementAndGet(), ::maxOf)
        try {
            delay(3)
            radio(seed.id.drop(1).toInt())
        } finally { inflight.decrementAndGet() }
    }
    check(calls.get() == 6 && maximum.get() == 2 && initial.picks.size == 50)
    val offline = discover(inputs,initial.state, now + 5,46, 50, 0) {
        calls.incrementAndGet()
        null
    }
    check(offline.tried == 0 && calls.get() == 6 && offline.picks.isNotEmpty())
    check(initial.picks.map { it.song.id }.intersect(offline.picks.map { it.song.id }.toSet()).isEmpty())
    val denial = discover(inputs,TasteState(), now, 47, 10, 12) { throw DiscoveryHttpError(403) }
    check(denial.limited && denial.tried == 2 && denial.state.misses.isEmpty())
    val blocked = discover(inputs,denial.state, now+60000, 47, 10, 12) { error("Cooldown") }
    check(blocked.limited && blocked.tried == 0)
    val retry = discover(inputs,denial.state, denial.state.retryAfter + 1, 47, 10, 2) { null }
    check(!retry.limited && retry.tried == 2 && retry.unmatched == 2 && retry.state.misses.size == 2)
    val failure = discover(inputs,initial.state, now + 6, 48, 10, 4) { throw java.io.IOException() }
    check(failure.errors == 2 && failure.state.misses.isEmpty() && failure.picks.isNotEmpty())
    check(discover(emptyList(), initial.state, now+6, 45, 50, 0) { null }.picks.isEmpty())
    val stale = discover(inputs, initial.state, now + DISCOVERY_EXPIRE + 1, 30, 50, 0) { null }
    check(stale.state.radios.isEmpty() && stale.picks.isEmpty())
    val miss = discover(inputs.take(1),TasteState(),now,99) { null }
    check(discover(inputs.take(1),miss.state,now+2500,99){ null }.tried == 0)
    val cancelled = runCatching { discover(inputs, TasteState(), now, 49) { throw CancellationException() } }.exceptionOrNull()
    check(cancelled is CancellationException)
    val started = CompletableDeferred<Unit>()
    val stopped = AtomicInteger()
    coroutineScope {
        val job = launch {
            discover(inputs,TasteState(), now, 30) {
                try { started.complete(Unit); awaitCancellation() } finally { stopped.incrementAndGet() }
            }
        }
        started.await()
        job.cancelAndJoin()
    }
    check(stopped.get() > 0)
    println("Cache, concurrent request cap, cancellation, cooldown, offline refresh and removal OK")
}

private fun scaleChecks() {
    val start = System.nanoTime()
    val items = List(12_000) { TasteInput("Item $it.flac","Artist ${it%360}","Work $it",132,it%31==0) }
    val local = tasteInputs(items)
    check(local.size == 12000)
    val anchor = TasteProfile(local,TasteState()).plan(1L, Random(934),50)
    check(anchor.size == 50 && anchor.distinctBy { it.author }.size == 50)
    val cache = TasteState(radios=anchor.mapIndexed { i,s -> radio(i).copy(seed=s.copy(id=sample(i).id)) })
    val size = encodeTaste(cache).toByteArray().size
    check(size < 600_000 && decodeTaste(encodeTaste(cache)) == cache)
    val profile = TasteProfile(local,cache)
    val picks = profile.rank(cache.radios,50,Random(55))
    check(picks.size == 50)
    var checks = 0
    check(runCatching { tasteInputs(items) { if (++checks > 6) throw CancellationException() } }
        .exceptionOrNull() is CancellationException)
    println("12,000 local entries, 50 queues, ${picks.size} picks, $size bytes cache in ${(System.nanoTime()-start)/1000000} ms")
}

internal fun runDiscoveryTests() = runBlocking {
    nameChecks()
    metadataChecks()
    rankingChecks()
    sessionChecks()
    scaleChecks()
}
fun main() = runDiscoveryTests()
