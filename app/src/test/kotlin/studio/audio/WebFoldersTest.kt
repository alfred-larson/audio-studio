package studio.audio

import okhttp3.Credentials
import okhttp3.Request
import org.json.JSONObject

fun main() {
    val endpoint = "https://cloud.example/albums/Моё"
    val password = "test# Доступ"
    val access = WebFolders.connect(endpoint, "mix", password)
    val root = access.address
    check(root.endsWith("/") && password !in root && "mix" !in root)
    val request = access.request(emptyList())
    val auth = Credentials.basic("mix", password, Charsets.UTF_8)
    check(request.url.toString() == root && request.method == "PROPFIND")
    check(request.header("Depth") == "1" && request.header("Authorization") == null)
    val authorization = requireNotNull(request.tag(AudioAuthorization::class.java))
    check(authorization.attach(request).header("Authorization") == auth)
    check(password !in access.toString() && auth !in request.toString() && auth !in authorization.toString())
    val nested = access.request(listOf("New mix #", "+ и ?"))
    check(nested.url.pathSegments.takeLast(3) == listOf("New mix #", "+ и ?", ""))
    val anonymous = WebFolders.connect(endpoint, "", "")
    check(anonymous.request(emptyList()).tag(AudioAuthorization::class.java) == null)
    for (invalid in listOf(
        "http://cloud.example/", "https://localhost/?token=value", "https://me:auth@cloud.example",
        "https://example.com/folder%2Fname/", "file:///local", "https://cloud.example/dir#n",
        "https://cloud.example/%0A", "not a url"
    )) check(runCatching { WebFolders.connect(invalid, "", "") }.isFailure)
    for ((user, key) in listOf("a:b" to "ok", "" to "missing", "u" to "", "u" to "bad\nvalue")) {
        check(runCatching { WebFolders.connect(endpoint, user, key) }.isFailure)
    }
    fun item(href: String, props: String = "", status: Int = 200) = """
        <d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop>
        <d:status>HTTP/1.1 $status OK</d:status></d:propstat></d:response>"""
    val folder = "<d:resourcetype><d:collection/></d:resourcetype>"
    fun body(s: String) = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">$s</d:multistatus>"""
    val xml = body(item(root, folder) + item("Demo%20A/", folder) + item("Demo%20A/", folder) +
        item("Beat.flac", "<d:displayname>Звук &amp; ритм.flac</d:displayname>") +
        item(root + "A%20B.ogg") + item("A%20B.ogg") + item("song.Mp3") +
        item("https://elsewhere.example/x.mp3") + item("http://cloud.example/albums/Моё/x.mp3") +
        item("../ghost.mp3") + item("Sub/hidden.flac") + item(".hidden.mp3") +
        item("note.txt") + item("hidden.mp3", status = 403) + item("cover.jpg") +
        item("unsafe%2Ffile.m4a") + item("unsafe%5Cfile.mp3") + item("rel.mp3?key=x") +
        item("broken.wav", "<d:getcontenttype>text/html</d:getcontenttype>"))
    val page = access.page(emptyList(), xml)
    check(page.folders.single().title == "Demo A")
    check(page.tracks.map { it.title } == listOf("A B", "song", "Звук & ритм")) { page.tracks }
    check(page.tracks.all { it.remote && it.uri.startsWith(DAV_REF) && "cloud" !in it.uri })
    check(page.filter("ритм").tracks.single().name == "Звук & ритм.flac")
    check(page.filter("demo").folders.size == 1)
    val vault = WebFolders.fromVault(JSONObject(access.forVault().toString()))
    val id = page.tracks.first().uri
    val (url, grant) = requireNotNull(vault.stream(id))
    check(url.toString() == root + "A%20B.ogg")
    val retry = Request.Builder().url(url).header("Range", "bytes=25-").build()
    check(requireNotNull(grant).attach(retry).header("Authorization") == auth)
    check(grant.attach(retry).header("Range") == "bytes=25-")
    for (address in listOf("https://elsewhere.example/file", root + "b.ogg", root + "A%20B.ogg?x")) {
        check(runCatching { grant.attach(retry.newBuilder().url(address).build()) }.isFailure)
    }
    val replacement = WebFolders.connect(endpoint, "mix", "new")
    check(replacement.stream(id)?.first == url)
    check(anonymous.stream(id) == null)
    check(WebFolders.connect(endpoint + "/Sub", "mix", password).stream(id) == null)
    check(WebFolders.connect(endpoint, "other", password).stream(id) == null)
    check(access.stream(id + "%2F") == null)
    check(access.stream(id.substringBeforeLast('/') + "/Li4vYy5mbGFj") == null)
    val child = access.page(listOf("Demo A"), body(item(root + "Demo%20A/%D0%9C%23%25.flac")))
    check(access.stream(child.tracks.single().uri)?.first?.pathSegments?.last() == "М#%.flac")
    val publicId = anonymous.page(emptyList(), xml).tracks.first().uri
    check(requireNotNull(anonymous.stream(publicId)).second == null)
    check(decodeTracks(encodeTracks(child.tracks)) == child.tracks)
    for (invalid in listOf(
        "<html/>", "<d:multistatus>", "<!DOCTYPE x><x/>", "<!ENTITY foo>", "<p/>", "x\u0000y",
        body("<d:p>".repeat(65) + "</d:p>".repeat(65)), body(item("a".repeat(20000)))
    )) check(runCatching { access.page(emptyList(), invalid) }.isFailure)
    val many = (1..1800).joinToString("") { item("$it.flac") }
    val bulk = access.page(emptyList(), body(many))
    check(bulk.tracks.size == 1800)
    check(bulk.tracks.map { it.uri }.distinct().size == 1800)
    println("WebDAV: root, nested DAV, UTF-8, strict origin, credentials on retries, invalid XML and 1800 tracks OK")
}
