package studio.audio

fun main() {
    val safe = LibraryTrack("content://media/external/audio/media/9", "Solar - Island.mp3",
        "Music", seconds = 123)
    val recording = safe.copy(uri="content://media/external/audio/media/10", folder="Recordings/Voice")
    val caller = safe.copy(uri="content://media/external/audio/media/11", folder="Notifications")
    val old = safe.copy(uri="content://com.android.providers.downloads.documents/document/12",
        name="Artist Second - Last week.opus", seconds=91)
    val personal = safe.copy(uri=SERVER_REF+"aaa", name="My private song.mp3")
    val project = safe.copy(uri=PROJECT_REF+"abcdef123456", name="Project - Draft")
    val shared = safe.copy(uri="content://media/external/audio/media/25", name="Secret - Voice.mp3", shared=true)
    val cloud = safe.copy(uri="content://drive/private/secret", name="My file - Test.flac")
    val book = MusicBook(tracks=listOf(safe, recording, caller, old, personal, project, shared, cloud), likes=listOf(safe.uri))
    val history = ListeningHistory(ids = listOf(old.uri, safe.uri))
    val local = discoveryLibrary(book, history, emptyList())
    check(local.size == 2 && local[0].liked && !local[1].liked)
    check(local[0].recent == 1 && local[1].recent == 0)
    check(local[0].song.query == "Solar Island" && local[1].song.query == "Artist Second Last week")
    val disabled = discoveryLibrary(book, history.copy(enabled=false), emptyList())
    check(disabled.all { it.recent == -1 } && disabled[0].liked)
    val device = DeviceSong.read(
        "content://media/external/audio/media/15", "Artist Seven — City Lights.flac",
        "City Lights", "<unknown>", "Album", "Music/A", 96000, 1, 0, 0, true)
    val other = DeviceSong.read("content://media/external/audio/media/16", "Local - Draft.mp3",
        "Draft", "Local", "B", "Download", 165000, 1, 0, 0, false)
    val extra = discoveryLibrary(book, history, listOf(device,device,other))
    check(extra.size == 3 && extra.last().song.query == "Artist Seven City Lights")
    check(extra.none { it.song.query.contains("content:") || it.song.query.contains('/') })
    println("Discovery inputs respect disabled history, source types, local tags and voice recording folders OK")
}
