package studio.audio

import java.util.concurrent.CancellationException

fun main() {
    val files = (1..4).map { n ->
        LibraryTrack("content://media/external/audio/media/$n", "Local$n.flac", "Набор/Файлы",
            artist = "   A+  ", album = "Выпуск 2", seconds = 43, number = n)
    }
    val x = files[0].copy(uri = "content://other/1", folder = "Другие/Файлы", artist = "A", album = "Выпуск 2")
    val missing = files[1].copy(uri = LINK_REF + "unknown", album = "", artist = "", folder = "example.org")
    val y = files[0].copy(uri = JELLY_REF + "account/s1", album = "Выпуск 10", number = 1, seconds = 800)
    val z = files[0].copy(uri = SERVER_REF + "account/s2", artist = "a+", number = 0, tagTitle = "Огонёк")
    val items = listOf(missing, x, y, z) + files.reversed() + x + missing
    val albums = CollectionIndex(items, CollectionKind.ALBUM)
    val rows = albums.results("", CollectionOrder.NAME)
    check(rows.size == 4 && rows.last().unnamed)
    check(rows.map { it.title } == listOf("Выпуск 2", "Выпуск 2", "Выпуск 10", "Без альбома"))
    val a = albums.results("", CollectionOrder.COUNT).first()
    check(a.songs == files + z && a.seconds == 215L)
    check(albums.results("", CollectionOrder.LENGTH).first().songs == listOf(y))
    check(albums.results("огонек", CollectionOrder.NAME) == listOf(a))
    check(albums.results("Local4", CollectionOrder.NAME) == listOf(a))
    check(albums.results("10", CollectionOrder.NAME).single().songs == listOf(y))
    check(albums.results("Выпуск 11", CollectionOrder.NAME).isEmpty())
    check(tracksFrom(files.first(), TrackSection.ALBUM, items, listOf(x)) == a.songs)
    val artists = CollectionIndex(items, CollectionKind.ARTIST).results("", CollectionOrder.COUNT)
    check(artists.first().songs.size == 6 && artists[1].songs == listOf(x) && artists.last().unnamed)
    val sources = CollectionIndex(items, CollectionKind.SOURCE).results("", CollectionOrder.NAME)
    check(sources.map { it.title }.toSet() == setOf("Jellyfin", "Мой сервер", "На устройстве", "HTTPS"))
    val folders = CollectionIndex(items, CollectionKind.FOLDER).entries.values.filter { it.title == "Файлы" }
    check(folders.size == 4 && folders.map { it.subtitle }.toSet().size == 4)
    val offline = CollectionIndex(items, CollectionKind.ARTIST, setOf(y.cacheKey))
    check(offline.entries.values.single().songs == listOf(y) + files.reversed())
    val local = CollectionIndex(items, CollectionKind.ALBUM, emptySet())
    check(local.entries.values.single().songs == files)
    val online = listOf(
        x.copy(uri = ARCHIVE_REF + "one/d.mp3", artist = "Свет", number = 2),
        y.copy(uri = ARCHIVE_REF + "one/e.ogg", artist = "Звук", number = 1),
        y.copy(uri = ARCHIVE_REF + "two/e.ogg", artist = "Звук", number = 1)
    )
    val bundle = CollectionIndex(online, CollectionKind.ALBUM).results("", CollectionOrder.COUNT)
    check(bundle.size == 2 && bundle.first().subtitle == "Разные исполнители")
    check(bundle.first().songs == listOf(online[1], online[0]))
    val large = List(12_000) { j -> x.copy(uri = "content://collection/$j", album = "Группа " + (j % 400)) }
    val index = CollectionIndex(large, CollectionKind.ALBUM)
    val all = index.results("", CollectionOrder.NAME)
    check(all.size == 400 && all.all { it.songs.size == 30 })
    check(all[123].title == "Группа 123")
    check(runCatching { CollectionIndex(large, CollectionKind.ARTIST) { throw CancellationException() } }.isFailure)
    check(runCatching { index.results("zz", CollectionOrder.LENGTH) { throw CancellationException() } }.isFailure)
    println("Collections: labels, compilation order, cross-source album, strict artist, offline, cancellation and 12k songs OK")
}
