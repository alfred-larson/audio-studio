package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrl

fun main() {
    val legacy = LibraryTrack("studio:archive/record/Folder/A #1.mp3", "Song A.mp3", artist = "Guest", seconds = 22)
    val streamUrl = ArchiveIndex.streamUrl(legacy.uri)!!
    check(streamUrl.toString() == "https://archive.org/download/record/Folder/A%20%231.mp3")
    check(ArchiveIndex.streamUrl("studio:archive/record/foo/../test.mp3") == null)
    check(ArchiveIndex.streamUrl("studio:archive/record/f\\test.mp3") == null)
    for (bad in listOf("bad#", ".", "private/../../name", "a//b", "b/danger.txt")) {
        check(ArchiveIndex.streamUrl("studio:archive/$bad") == null)
    }
    check(durationLabel(3664) == "1:01:04" && durationLabel(12) == "0:12")
    check(playlistLink("https://media.example/u/a.m3u8?k=xxx") != null)
    val manifest = """
        #EXTM3U
        #EXTINF:42,Тёплый, лёд
        https://media.example/u/a.mp3?private=SECRET#part1
        https://media.example/u/a.mp3?private=SECRET#part2
        #EXTINF:-1,Пропущено
        http://no.tls/track.ogg
        /audio/folder/two.ogg
        //no.example/file.mp3
        file:///track.mp3
        content://authority/test.wav
        https://user:password@example.org/test.m4a
        https://example.org/list.m3u8
        #EXTINF:94,Другая запись.flac
        https://media.example/u/three.flac
    """.trimIndent()
    val group = parseM3u("\uFEFF" + manifest.replace("\n", "\r\n"), "https://media.example/u/sets.m3u".toHttpUrl())
    check(group.entries.size == 3 && group.duplicates == 1 && group.skipped == 6)
    val tracks = group.entries.map { it.track } + legacy
    check(tracks[0].title == "Тёплый, лёд" && tracks[0].seconds == 42)
    check(tracks[1].title == "two")
    check(tracks[2].name == "Другая запись.flac")
    val encoded = encodeTracks(tracks)
    check(!encoded.contains("SECRET") && !encoded.contains("https"))
    check(decodeTracks(encoded) == tracks)
    check(decodeTracks("""[{},1,{"uri":"file:///a","name":"a.mp3"}]""").single().title == "a")
    check(tracks.matches("ЛЕД тепл").size == 1 && tracks.matches("guest song").single() == legacy)
    check("Song.ver.2".withoutAudioExtension() == "Song.ver.2")
    check("x.a.flac".withoutAudioExtension() == "x.a")
    check(runCatching { parseM3u("#EXTM3U\n#EXT-X-TARGETDURATION:5\nhttps://media.example/a.mp3") }.isFailure)
    check(runCatching { parseM3u("../private.mp3") }.isFailure)
    check(runCatching { parseM3u("https://media.example/" + "a".repeat(8193)) }.isFailure)
    check(listOf(0, 1, 2, 5, 11, 12, 21, 32, 114, 125).map(::trackCountText) ==
        listOf("0 треков", "1 трек", "2 трека", "5 треков", "11 треков", "12 треков", "21 трек", "32 трека", "114 треков", "125 треков"))
    println("Legacy stream addresses, M3U, old library and local search OK")
}
