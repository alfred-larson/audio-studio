package studio.audio

fun main() {
    val first = "content://media/external/audio/media/56"
    val second = "content://com.android.externalstorage.documents/document/primary%3AMusic%2FB.flac"
    val third = "content://org.example.documents/music/file.M3U8?src=abc"
    val audio = sharedDocuments("Audio/FLAC; charset=utf-8", listOf(first, first, second))
    check((audio as SharedContent.Audio).entries == listOf(first, second))
    check((sharedDocuments("audio/*", listOf(third)) as SharedContent.Playlist).entry == third)
    check(sharedDocuments("application/vnd.apple.mpegurl", listOf(first)) is SharedContent.Playlist)
    check(sharedDocuments("audio/x-mpegurl", listOf(first, second)) === SharedContent.Unsupported)
    check(sharedDocuments("audio/ogg", listOf(first, third)) === SharedContent.Unsupported)
    check(sharedDocuments("image/jpeg", listOf(first)) === SharedContent.Unsupported)
    check(sharedDocuments(null, listOf(first)) === SharedContent.Unsupported)
    for (bad in listOf("", "file:///tmp/track.mp3", "https://example.test/clip.mp3", "content://",
        "content://studio.audio/secret", "content://studio.audio.provider/export",
        "content://foo@", "content://foo", "content://foo/", "content://host/a\nb",
        "content://bad path/foo", "content://a\\b/song", "content://host/" + "a".repeat(8192))) {
        check(sharedDocuments("audio/ogg", listOf(bad)) === SharedContent.Unsupported) { bad }
    }
    val url = "https://example.test/clip.mp3?t=abc&b=3"
    val text = sharedText("Проверка — $url") as SharedContent.Link
    check(text.url == url && text.label == "Проверка")
    check(sharedText("https://example.test/files/set.m3u8") is SharedContent.Link)
    check((sharedText("  Две   записи\nАвтор") as SharedContent.Query).text == "Две записи Автор")
    for (bad in listOf(" ", "https://name:password@example.test/song.mp3", "file:///tmp/test",
        "content://docs/a", "http://example.test/clip.mp3", "$url\n$url", "https://example.test/page.html",
        "a".repeat(12289))) check(sharedText(bad) === SharedContent.Unsupported)
    println("Android shares: audio MIME, batch order, duplicate URIs, M3U, HTTPS and rejection of unsafe inputs OK")
}
