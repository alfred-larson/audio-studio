package studio.audio

fun main() {
    val external = "content://com.android.externalstorage.documents/"
    val single = external + "document/primary%3AMusic%2FMy%20Song.mp3"
    val tree = external + "tree/primary%3AMusic/document/primary%3aMusic%2fMy%20Song.mp3"
    val other = single.replace("Music", "Recordings")
    val media = "content://media/external/audio/media/999"
    val download = "content://com.android.providers.downloads.documents/document/msf%3A999"
    val document = "content://com.android.providers.media.documents/document/audio%3A999"
    check(TrackFileId.read(single)?.id == "primary:Music/My Song.mp3")
    check(TrackFileId.read(single) == TrackFileId.read(tree))
    check(TrackFileId.read(single) != TrackFileId.read(other))
    check(TrackFileId.read(download) != TrackFileId.read(document))
    check(TrackFileId.read(media)?.media == true && TrackFileId.read(download)?.media == false)
    check(TrackFileId.read(document)?.media == false)
    check(TrackFileId.read(media.replace("external", "external_primary"))?.media == true)
    check(TrackFileId.read(media.replace("external", "ABC1-111A"))?.media == true)
    check(matchesLocalAudio("Audio", "audio/mpeg"))
    check(matchesLocalAudio("Audio.OGG", "application/ogg"))
    check(matchesLocalAudio("Audio.webm", "video/webm"))
    check(matchesLocalAudio("Audio.FLAC", "application/octet-stream"))
    check(!matchesLocalAudio("Audio.mp3", "vnd.android.document/directory"))
    check(!matchesLocalAudio("Audio.mp3", "text/plain"))
    check(!matchesLocalAudio("Audio.zip", "application/octet-stream"))
    check(!matchesLocalAudio("", "audio/mpeg"))
    val stamp = TrackFileStamp(1, 2, 1024, 600, 7)
    check(stamp != stamp.copy(inode = 3) && stamp != stamp.copy(device = 4))
    check(stamp != stamp.copy(bytes = 0) && stamp != stamp.copy(nanos = 8))
    for (bad in listOf(
        "", "studio:project/123", "studio:link/123", "https://example.test/recording.mp3",
        "file:///data/user/0/studio.audio/cache/recording.mp3", "content://other.app/song/1",
        media.substringBeforeLast('/'), media + "/other", media + "?id=3", media + "#4",
        media.replace("media/", "media.evil/"), media.replace("999", "0"),
        media.replace("999", "-2"), media.replace("999", "9223372036854775808"),
        media.replace("audio", "video"), media.replace("external", "internal"),
        media.replace("external", "---------"),
        single.replace(".documents/", ".documents.test/"), single + "/children", single + "?foo",
        external + "tree/primary%3AMusic", external + "document/primary%3A",
        external + "document/..", external + "document/foo%2F..%2Fbar",
        external + "document/%2F", external + "document/%", single + "%00", single + "%FF"
    )) check(TrackFileId.read(bad) == null) { "Accepted invalid URI $bad" }

    fun audio(uri: String) = LibraryTrack(uri, "My Song.mp3")
    val library = listOf(single, tree, other, download).map(::audio)
    val preview = listOf(audio(media), audio(other))
    val book = MusicBook(library).create("Сохранённое", library).add(library, FAVORITES)
        .playFrom(OPEN_ALBUM, null, false, preview).playNext(audio(single), other)
    val ids = setOfNotNull(TrackFileId.read(single), TrackFileId.read(media))
    val aliases = book.fileReferences(ids)
    check(aliases == setOf(single, tree, media))
    val remaining = aliases.fold(book) { now, uri -> now.remove(ALL_MUSIC, uri) }
    val expected = listOf(other, download)
    check(remaining.tracks.map { it.uri } == expected && remaining.likes == expected)
    check(remaining.lists.single().ids == expected && remaining.lineup == listOf(audio(other)))
    check(remaining.queue.extras.isEmpty() && remaining.queue.order.none { it in aliases })
    check(remaining.preview == listOf(audio(other)))
    check(MusicBook.read(remaining.tracks, remaining.settings(true), remaining.preview) == remaining)
    check(book.tracks.size == 4 && book.preview == preview)
    println("Local file IDs, unsupported URIs, exact aliases, same-title tracks and queue cleanup OK")
}
