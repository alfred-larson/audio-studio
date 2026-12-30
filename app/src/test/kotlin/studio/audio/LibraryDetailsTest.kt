package studio.audio

import kotlin.coroutines.cancellation.CancellationException

fun main() {
    val source = LibraryTrack("content://documents/tree/home/1", "night_rec_09.flac", "Sessions")
    val meta = ReadTags("Afterglow", "A+", "Evening", "4/11", 432_000L)
    val book = MusicBook(tracks = listOf(source), likes = listOf(source.uri))
        .create("One", listOf(source)).playFrom(OPEN_ALBUM, null, album = listOf(source))
    val updated = book.withTags(source.uri, meta)
    val saved = updated.tracks.single()
    check(saved.title == "Afterglow" && saved.name == source.name && saved.number == 4 && saved.seconds == 9)
    check(updated.withTags(source.uri, meta) === updated)
    check(book.withTags("content://documents/missing", meta) === book)
    check(updated.lineup.single() == saved && updated.likes == book.likes && updated.lists == book.lists)
    check(updated.group(updated.lists.first().id).single() == saved)
    check(decodeTracks(encodeTracks(updated.tracks)).single() == saved)
    for (q in listOf("night rec", "Afterglow", "Evening", "Sessions 09")) {
        check(updated.tracks.matches(q).single() == saved) { "Search $q" }
    }
    val anonymous = ReadTags("https://host.example/?secret=never", "<unknown>", "\u0000", "42x", 0)
    check(anonymous.applyTo(source) === source)
    val project = source.copy(uri = PROJECT_REF + "b336a860-3e09-4dab-b935-c37d47cf292c", name = "Mix test")
    check(meta.applyTo(project) === project)
    val link = source.copy(uri = LINK_REF + "a".repeat(43), artist = "Pinned", name = "My label.flac")
    check(meta.applyTo(link).run { title == "My label" && artist == "Pinned" && seconds == 9 && album == "Evening" })
    val device = source.copy(uri = "content://media/external/audio/media/9", name = "Label.mp3", number = 6)
    check(meta.applyTo(device).run { title == "Label" && number == 6 })
    val other = saved.copy(uri = "content://documents/2", tagTitle = "Take 2", artist = "a+", number = 2)
    val another = saved.copy(uri = "content://documents/3", artist = " A+ ", album = "Night", tagTitle = "Other")
    val different = saved.copy(uri = "content://documents/4", artist = "A")
    val missing = saved.copy(uri = "content://documents/5", number = 0)
    val collection = listOf(saved, different, another, missing)
    val temporary = listOf(other, different, saved, saved)
    check(tracksFrom(saved, TrackSection.ARTIST, collection, temporary) == listOf(saved, another, missing, other))
    check(tracksFrom(saved, TrackSection.ALBUM, collection, temporary) == listOf(other, saved, missing))
    check(tracksFrom(source, TrackSection.ARTIST, collection, temporary).isEmpty())
    check(tracksFrom(source, TrackSection.ALBUM, collection, temporary).isEmpty())
    val a = saved.copy(uri = ARCHIVE_REF + "studio/one.mp3")
    val b = different.copy(uri = ARCHIVE_REF + "studio/two.ogg")
    val c = other.copy(uri = ARCHIVE_REF + "studio2/one.mp3")
    check(tracksFrom(a, TrackSection.ALBUM, collection + b, listOf(c)) == listOf(b, a))
    val many = List(12_000) { saved.copy(uri = "content://device/$it", number = 12000 - it) }
    val ordered = tracksFrom(many.first(), TrackSection.ALBUM, many, many)
    check(ordered == many.reversed())
    check(runCatching {
        tracksFrom(saved, TrackSection.ARTIST, many, many) { throw CancellationException() }
    }.exceptionOrNull() is CancellationException)
    println("Track details: filenames, read tags, strict artist identity, album order, compilations, 12k entries, durable labels and queue consistency OK")
}
