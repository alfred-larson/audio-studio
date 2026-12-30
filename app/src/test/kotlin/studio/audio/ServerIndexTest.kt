package studio.audio

import org.json.JSONArray
import org.json.JSONObject

fun main() {
    val endpoint = "https://player.example:1234/my%20music/"
    val token = "local+test?&key=private"
    val access = ServerAccess.create(endpoint + "rest/", token)
    val ping = access.pingUrl()
    check(access.address == endpoint && access.host == "player.example")
    check(ping.encodedPath == "/my%20music/rest/ping.view")
    check(ping.queryParameter("apiKey") == token && ping.queryParameter("c") == "AudioStudio")
    check(ping.queryParameterNames == setOf("v", "f", "apiKey", "c"))
    check(access.toString() == "ServerAccess(private)")
    check(token !in access.toString())
    check(ping == ServerAccess.fromVault(access.forVault()).pingUrl())
    check(ServerAccess.create("https://player.example", token).pingUrl().encodedPath == "/rest/ping.view")
    for (bad in listOf(
        "http://player.example", "player.example", "https://user:pw@player.example",
        "https://user@player.example", "https://player.example/?apiKey=$token",
        "https://player.example/abc#/test", "https://player.example/a%2fb",
        "https://player.example/a\nb", "https://player.example/a\\b", "https://player.example/a%00b"
    )) check(runCatching { ServerAccess.create(bad, token) }.isFailure)
    for (bad in listOf("", " ", "12345", "a".repeat(513), "Secret key", "аккаунт", "123\nxxx")) {
        check(runCatching { ServerAccess.create(endpoint, bad) }.isFailure)
    }

    fun response(root: String, data: JSONObject) =
        JSONObject().put("subsonic-response", JSONObject().put("status", "ok").put(root, data)).toString()
    val albums = ServerQuery(ServerSection.ALBUMS, offset = 32)
    check(access.queryUrl(albums).queryParameter("type") == "newest")
    check(access.queryUrl(albums).queryParameter("offset") == "32")
    val playlists = ServerQuery(ServerSection.PLAYLISTS)
    val sets = JSONArray()
    repeat(SERVER_BATCH) { i ->
        sets.put(JSONObject().put("id", "set&i=$i").put("name", "Тест $i")
            .put("artist", "Алёна").put("songCount", i + 1).put("duration", 600))
    }
    val page = access.page(albums, response("albumList2", JSONObject().put("album", sets)))
    check(page.next == 64 && page.collections.size == 32)
    check(page.collections[1].description == "Алёна · 2 трека · 10:00")
    check(page.append(page).next == null)
    val lists = access.page(playlists, response("playlists", JSONObject().put("playlist", sets)))
    check(lists.next == null && lists.collections.first().playlist)
    val album = albums.copy(collection = page.collections.first())
    val playlist = playlists.copy(collection = lists.collections.first())
    check(access.queryUrl(album).encodedPath.endsWith("/getAlbum.view"))
    check(access.queryUrl(playlist).encodedPath.endsWith("/getPlaylist.view"))
    check(access.queryUrl(playlist).queryParameter("id") == "set&i=0")

    val search = ServerQuery(ServerSection.TRACKS, "трек & сэмпл? slash/ +", 64)
    val searchUrl = access.queryUrl(search)
    check(searchUrl.queryParameter("songOffset") == "64")
    check(searchUrl.queryParameter("query") == search.term)
    val mix = ServerQuery(ServerSection.MIX)
    check(access.queryUrl(mix).encodedPath.endsWith("/getRandomSongs.view"))
    val songs = JSONArray()
    val ids = listOf("1", "3dd1e000-1234", "A/..?x#1+", "моя запись & ～", "Сэмпл 🔊")
    repeat(SERVER_BATCH) { i ->
        songs.put(JSONObject().put("id", ids.getOrElse(i) { i.toString() })
            .put("title", "Запись $i").put("suffix", if (i == 0) "FLAC" else "dat")
            .put("artist", "Тестовый артист").put("album", "Набор").put("duration", 65))
    }
    val searchPage = access.page(search, response("searchResult3", JSONObject().put("song", songs)))
    check(searchPage.next == 96)
    val items = searchPage.tracks
    check(items.size == SERVER_BATCH)
    check(items.first().detail == "Тестовый артист · FLAC · 1:05")
    check(items[1].title == "Запись 1" && items[1].detail == "Тестовый артист · 1:05")
    val encoded = encodeTracks(items)
    check(decodeTracks(encoded) == items && !encoded.contains(token) && !encoded.contains("player.example"))
    val rotated = ServerAccess.create(endpoint, "ANOTHER_KEY")
    val other = ServerAccess.create(endpoint + "other", token)
    items.take(ids.size).forEachIndexed { index, track ->
        check(track.remote)
        val u = requireNotNull(access.streamUrl(track.uri))
        check(u.queryParameter("apiKey") == token && u.queryParameter("format") == "raw")
        check(u.queryParameter("id") == ids[index] && u.encodedPath.endsWith("/stream.view"))
        check(other.streamUrl(track.uri) == null)
        check(rotated.streamUrl(track.uri)?.queryParameter("apiKey") == "ANOTHER_KEY")
        check(access.streamUrl(track.uri + "/etc") == null)
    }
    check(access.streamUrl("content://media/1") == null)
    check(access.page(album, response("album", JSONObject().put("song", songs))).tracks == items)
    check(access.page(playlist, response("playlist", JSONObject().put("entry", songs))).tracks == items)
    check(access.page(mix, response("randomSongs", JSONObject().put("song", songs))).next == null)
    songs.put(songs.getJSONObject(0))
    for (flag in listOf("isVideo", "isDir"))
        songs.put(JSONObject().put("id", flag).put(flag, true).put("title", flag))
    for (id in listOf("", token, "https://some.host", "\rline", "a".repeat(385)))
        songs.put(JSONObject().put("id", id).put("title", "bad"))
    songs.put(JSONObject().put("id", "next").put("title", token))
    check(access.page(playlist, response("playlist", JSONObject().put("entry", songs))).tracks == items)
    check(access.page(search, response("searchResult3", JSONObject())).tracks.isEmpty())
    for (code in listOf(10, 20, 40, 41, 43, 44, 50, 60, 70, 90)) {
        val message = JSONObject().put("subsonic-response", JSONObject().put("status", "failed")
            .put("error", JSONObject().put("code", code).put("message", token))).toString()
        val failure = runCatching { access.checkResponse(message) }.exceptionOrNull() ?: error("No error")
        check(token !in failure.message.orEmpty())
    }
    println("OpenSubsonic HTTPS, credentials, query encoding, albums, playlists, mix, pages, duplicate and private data filtering OK")
}
