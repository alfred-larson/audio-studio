package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

fun main() {
    val endpoint = "https://studio.example:9443/media/"
    val device = "902abcd1-37a2-4c1d-9270-e72aab88c0a9"
    val user = "02468ace-0246-8ace-0246-8ace02468ace"
    val normalized = user.replace("-", "")
    val portal = JellyPortal.create(endpoint, "6.23", device)
    val secret = "TEMPORARY_mock_secret_token"
    val token = "ONLY_JELLYFIN_mock_session_TOKEN"
    val other = "0123456789abcdef0123456789abcdef"
    fun id(index: Int) = index.toString(16).padStart(32, '0')
    fun invalid(make: () -> Any?) { check(runCatching(make).isFailure) }
    fun Request.headerValue(): String {
        check(header("Authorization") == null)
        check(secret !in toString() && token !in toString())
        val auth = requireNotNull(tag(AudioAuthorization::class.java))
        invalid { auth.attach(newBuilder().url("https://elsewhere.example/same").build()) }
        invalid { auth.attach(newBuilder().url(url.newBuilder().addQueryParameter("a", "1").build()).build()) }
        return requireNotNull(auth.attach(this).header("Authorization"))
    }
    fun Request.json(): JSONObject {
        val buffer = Buffer()
        requireNotNull(body).writeTo(buffer)
        return JSONObject(buffer.readUtf8())
    }

    for (url in listOf("https://user:pass@example.org", "http://local", "https://server.example?q=1",
        "https://a.example/p%2Fq", "https://a.example/#frag", "https://a.example/a\\b")) {
        invalid { JellyPortal.create(url, "6.23") }
    }
    invalid { JellyPortal.create(endpoint, "A\"\r\n", device) }
    invalid { JellyPortal.create(endpoint, "6.23", "abc") }
    for (otherUrl in listOf("http://studio.example:9443/media/", "https://studio.example/media/",
        "https://studio.example:9443/media-alt/", endpoint + "../elsewhere")) {
        invalid { portal.authorization(otherUrl.toHttpUrl(), token) }
    }
    val start = portal.start()
    check(start.method == "POST" && start.url.toString() == endpoint + "QuickConnect/Initiate")
    val hdr = start.headerValue()
    check("DeviceId=\"$device\"" in hdr && "Token=" !in hdr && "Version=\"6.23\"" in hdr)
    fun initial(value: String = "039124", key: String = secret) =
        JSONObject().put("Code", value).put("Secret", key).toString()
    invalid { portal.challenge(initial("1234A6")) }
    invalid { portal.challenge(initial("1234567")) }
    invalid { portal.challenge(initial(key = "not-valid")) }
    val code = portal.challenge(initial())
    check(code.code == "039124" && secret !in code.toString())
    val exchange = code.exchange()
    check(exchange.method == "POST" && exchange.url.toString() == endpoint + "Users/AuthenticateWithQuickConnect")
    check(exchange.headerValue() == hdr && exchange.json().getString("Secret") == secret)
    fun data(uid: String = user, session: String = token, play: Boolean = true, download: Boolean = true) =
        JSONObject().put("AccessToken", session).put("User", JSONObject().put("Id", uid)
            .put("Policy", JSONObject().put("EnableMediaPlayback", play)
                .put("EnableContentDownloading", download))).toString()
    invalid { code.accept(data(uid = id(0))) }
    invalid { code.accept(data(play = false)) }
    val disabled = JSONObject(data())
    disabled.getJSONObject("User").getJSONObject("Policy").put("IsDisabled", true)
    invalid { code.accept(disabled.toString()) }
    invalid { code.accept(data(download = false)) }
    invalid { code.accept(data(session = "$token\nfoo")) }
    invalid { code.accept(data(session = normalized)) }
    val source = code.accept(data())
    val restored = JellyServer.fromVault(source.forVault(), "6.24")
    check(token !in restored.toString() && restored.address == endpoint && restored.host == "studio.example")
    check(secret !in source.forVault().toString())
    val albums = ServerQuery(ServerSection.ALBUMS)
    val request = restored.request(albums)
    check(request.url.queryParameter("userId") == normalized && request.url.queryParameter("limit") == "32")
    check(request.url.queryParameter("includeItemTypes") == "MusicAlbum")
    check(request.url.queryParameter("enableImages") == "false")
    check("CanDownload" in request.url.queryParameter("fields").orEmpty())
    check(request.headerValue() == hdr.replace("6.23", "6.24") + ", Token=\"$token\"")
    fun result(items: JSONArray, total: Int = items.length()) =
        JSONObject().put("Items", items).put("TotalRecordCount", total).toString()
    fun group(kind: String, index: Int) = JSONObject().put("Type", kind).put("Id", id(index))
        .put("Name", "Группа $index").put("ChildCount", 38).put("AlbumArtist", "Студия")
    val collections = result(JSONArray().put(group("MusicAlbum", 100)).put(group("Playlist", 102))
        .put(group("Playlist", 103).put("MediaType", "Video")))
    val album = restored.page(albums, collections).collections.single()
    check(!album.playlist && album.id == id(100) && "Студия" in album.description && "38 треков" in album.description)
    val lists = ServerQuery(ServerSection.PLAYLISTS)
    val list = restored.page(lists, collections).collections.single()
    check(list.playlist && list.id == id(102))
    val playlist = lists.copy(collection = list)
    check(restored.request(playlist).url.encodedPath == "/media/Playlists/${id(102)}/Items")
    val detail = albums.copy(collection = album)
    check(restored.request(detail).url.queryParameter("parentId") == id(100))
    check(restored.request(detail).url.queryParameter("includeItemTypes") == "Audio")
    invalid { source.request(detail.copy(collection = album.copy(id = "../unsafe"))) }
    invalid { source.request(albums.copy(offset = -1)) }
    val find = ServerQuery(ServerSection.TRACKS, "барабаны & bass")
    check(source.request(find).url.queryParameter("searchTerm") == find.term)
    val shuffle = ServerQuery(ServerSection.MIX)
    check(source.request(shuffle).url.queryParameter("sortBy") == "Random")
    fun entry(i: Int) = JSONObject().put("Id", id(i)).put("Type", "Audio").put("CanDownload", true)
        .put("PlayAccess", "Full").put("Name", "Метка $i").put("Artists", JSONArray().put("Студия").put("Студия"))
        .put("Container", "FLAC").put("IndexNumber", i).put("ParentIndexNumber", 2)
        .put("Album", "Проба").put("RunTimeTicks", 450_100_000L)
    val first = JSONArray()
    repeat(32) { first.put(entry(it + 1)) }
    val page = source.page(detail, result(first, 38))
    check(page.next == 32 && page.tracks.size == 32)
    check(source.page(shuffle, result(first, 38)).next == null)
    val next = detail.copy(offset = requireNotNull(page.next))
    check(source.request(next).url.queryParameter("startIndex") == "32")
    val more = JSONArray()
    repeat(6) { more.put(entry(it + 33)) }
    val all = page.append(source.page(next, result(more, 38)))
    check(all.next == null && all.tracks.size == 38)
    val track = page.tracks.first()
    check(track.uri.startsWith(JELLY_REF) && track.artist == "Студия" && track.album == "Проба")
    check(track.seconds == 45 && track.number == 1001 && track.name == "Метка 1.flac")
    check(token !in track.toString() && normalized !in track.uri && "studio.example" !in track.toString())
    val (url, auth) = requireNotNull(restored.stream(track.uri))
    check(url.toString() == endpoint + "Items/${id(1)}/Download")
    check(token in auth.attach(Request.Builder().url(url).build()).header("Authorization").orEmpty())
    invalid { auth.attach(Request.Builder().url(endpoint + "Items/${id(2)}/Download").build()) }
    check(code.accept(data(uid = other)).stream(track.uri) == null)
    check(code.accept(data(session = other)).stream(track.uri)?.first == url)
    check(restored.stream(track.uri + "?foo") == null && restored.stream(track.uri + "/../more") == null)
    val denied = JSONArray().put(entry(0)).put(entry(13).put("Id", "Injected/id"))
        .put(entry(14).put("IsFolder", true)).put(entry(15).put("CanDownload", false))
        .put(entry(16).put("CanDownload", JSONObject.NULL)).put(entry(17).put("PlayAccess", "None"))
        .put(entry(18).put("Name", token)).put(entry(19).put("Name", "https://test.invalid/"))
        .put(entry(20).put("Type", "Video"))
    check(source.page(playlist, result(denied)).tracks.isEmpty())
    val out = source.logout()
    check(out.method == "POST" && out.url.toString() == endpoint + "Sessions/Logout" && token in out.headerValue())
    println("Jellyfin Quick Connect, isolated accounts, encrypted vault DTO, 38 tracks, permissions, logout OK")
}
