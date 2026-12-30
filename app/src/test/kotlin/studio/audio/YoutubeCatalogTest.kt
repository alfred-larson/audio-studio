package studio.audio

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

private const val sampleId = "abcdefgh123"
private const val secondId = "ABCD1234567"
private const val lastId = "abcXYZ-1234"

private fun column(vararg parts: String) = JSONObject().put("musicResponsiveListItemFlexColumnRenderer",
    JSONObject().put("text", JSONObject().put("runs", JSONArray().apply {
        parts.forEach { put(JSONObject().put("text", it)) }
    })))

private fun result(id: String, title: String, artist: String) = JSONObject().put("musicResponsiveListItemRenderer",
    JSONObject().put("playlistItemData", JSONObject().put("videoId", id)).put("flexColumns",
        JSONArray().put(column(title)).put(column(artist, " • ", "Album", " • ", "1:19")).put(column("123 plays"))))

private fun musicPage(first: Boolean): String {
    val shelf = JSONObject().put("contents", JSONArray().apply {
        put(result("bad", "Wrong ID", "Test"))
        if (first) put(result(secondId, "A different song", "Artist"))
        put(result(if (first) sampleId else lastId, "3", "Artist"))
        put(result(if (first) sampleId else lastId, "Duplicate", "Artist"))
    }).put("continuations", JSONArray().put(JSONObject().put("nextContinuationData",
        JSONObject().put("continuation", "NEXT%3D%3D"))))
    if (!first) return JSONObject().put("continuationContents", JSONObject().put("musicShelfContinuation", shelf)).toString()
    val section = JSONObject().put("sectionListRenderer", JSONObject().put("contents",
        JSONArray().put(JSONObject().put("musicShelfRenderer", shelf))))
    val tab = JSONObject().put("tabRenderer", JSONObject().put("content", section))
    return JSONObject().put("contents", JSONObject().put("tabbedSearchResultsRenderer",
        JSONObject().put("tabs", JSONArray().put(tab)))).toString()
}

private suspend fun musicSearchAndDates() {
    val query = "Artist - :3"
    var requests = 0
    val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val input = Buffer()
        request.body!!.writeTo(input)
        val data = JSONObject(input.readUtf8())
        check(request.header("Cookie") == null && request.header("Authorization") == null)
        check(url.isHttps && url.queryParameter("key") == null)
        val response = when (++requests) {
            1 -> {
                check(url.host == "music.youtube.com" && data.getString("query") == query)
                check(data.has("params") && !data.has("videoId"))
                musicPage(true)
            }
            2 -> {
                check(url.host == "music.youtube.com" && url.queryParameter("continuation") == "NEXT==")
                check(!data.has("query") && !data.has("params"))
                musicPage(false)
            }
            else -> {
                check(url.host == "www.youtube.com" && data.getString("videoId") == sampleId)
                check(url.queryParameter("fields")!!.endsWith("dateText/simpleText") && data.length() == 2)
                val date = if (requests == 3) "Premiered Jan 3, 2021" else "3 years ago"
                """{"contents":{"twoColumnWatchNextResults":{"results":{"results":{"contents":[{},
                    {"videoPrimaryInfoRenderer":{"dateText":{"simpleText":"$date"}}}]}}}}}"""
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(response.toResponseBody()).build()
    }.build()
    val api = YoutubeMusicMetadata(http)
    try {
        val first = api.searchSongs(query)
        check(first.music && first.tracks.map { it.id } == listOf(sampleId, secondId))
        val song = first.tracks.first()
        check(song.artist == "Artist" && song.title == "3" && song.duration == 79)
        val page = api.searchSongs(query, (first.next as YoutubePageKey.Songs).token)
        check(page.tracks.single().id == lastId && page.next == null)
        check(api.publishedOn(sampleId) == "03.01.2021")
        check(api.publishedOn(sampleId) == null)
        check(runCatching { api.publishedOn("bad?id=1") }.isFailure)
        check(runCatching { api.searchSongs(query, "&a=b") }.isFailure)
        check(requests == 4)
    } finally { api.close() }
}

private suspend fun dates() {
    check(youtubeUploadDate("20240229") == "29.02.2024")
    check(youtubeUploadDate("20250229") == null && youtubeUploadDate("19900101") == null)
    val one = JSONObject().put("id", sampleId).put("title", ":3").put("channel", "Artist")
        .put("upload_date", "20251003").put("url", "http://untrusted.invalid")
    val page = videoPage(JSONObject().put("entries", JSONArray().put(one).put(one).put(JSONObject())), 20, 3)
    check(page.next == YoutubePageKey.Videos(23))
    check(page.tracks.single().page == "https://www.youtube.com/watch?v=$sampleId")
    check(page.tracks.single().published == "03.10.2025")
    val visited = arrayListOf<String>()
    val shown = linkedMapOf<String, String>()
    var now = 100L
    val dates = YoutubeDates({ now }) { id ->
        now += 800L
        visited.add(id)
        if (id == secondId) throw DiscoveryHttpError(429, 360)
        if (id == sampleId) "02.01.2020" else null
    }
    val ids = listOf("private", sampleId, sampleId, secondId, lastId)
    dates.visible(ids, shown::put)
    check(shown.keys == setOf(sampleId) && visited == listOf(sampleId, secondId))
    shown.clear()
    now += 301_000
    dates.visible(ids, shown::put)
    check(shown[sampleId] == "02.01.2020" && visited.size == 2)
    now += 60_000
    dates.visible(listOf(lastId), shown::put)
    dates.visible(listOf(lastId), shown::put)
    check(visited.size == 3 && visited.last() == lastId)
}

private suspend fun publicSearch() {
    var calls = 0
    val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val payload = Buffer()
        req.body!!.writeTo(payload)
        val data = JSONObject(payload.readUtf8())
        check(req.header("Cookie") == null && req.header("Authorization") == null)
        check(req.url.host == "music.youtube.com" && req.url.pathSegments.last() == "search")
        check(req.url.isHttps && data.getString("query") == "Artist - :3")
        calls++
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
            .code(if (calls == 1) 200 else 403).message("Response").body(musicPage(true).toResponseBody()).build()
    }.build()
    val api = YoutubeMusicMetadata(http)
    try {
        val ordinary = YoutubePage(listOf(YoutubeTrack(sampleId, "A", "B", 60, null)), YoutubePageKey.Videos(20))
        val first = api.searchCatalog("Artist", null) { check(it == 0); ordinary }
        check(first == ordinary && calls == 0)
        val end = YoutubePage(emptyList(), null)
        val more = api.searchCatalog("Artist", first.next) { check(it == 20); end }
        check(more == end && calls == 0)
        val denied = runCatching { api.searchCatalog("Artist", null) { throw DiscoveryHttpError(403, 0) } }
        check((denied.exceptionOrNull() as? DiscoveryHttpError)?.code == 403 && calls == 0)
        val alternative = api.searchCatalog("Artist - :3", null) { end }
        check(alternative.music && alternative.tracks.first().title == "3" && calls == 1)
        val blocked = runCatching { api.searchCatalog("Artist - :3", null) { end } }
        check((blocked.exceptionOrNull() as? DiscoveryHttpError)?.code == 403 && calls == 2)
    } finally { api.close() }
}

fun main() = runBlocking {
    publicSearch()
    musicSearchAndDates()
    dates()
    println("YouTube Music exact song, pagination, deduplication, upload dates, cache and cooldown OK")
}
