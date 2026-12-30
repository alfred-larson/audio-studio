package studio.audio

fun main() {
    fun track(n: Int, title: String?, artist: String?, album: String?, id: Long,
              directory: String, slot: Int = 0, music: Boolean = true) = DeviceSong.read(
        "content://media/external/audio/media/$n", "Файл-$n.M4A", title, artist, album, directory,
        n * 1800L, 1_000L + n, id, slot, music
    )
    val a = track(1, "Тёмно", "Искра", "Лёд", 12L, "Music/Test/", 1003)
    val b = track(2, "Свет", "Гость", "Лёд", 12L, "Music/Test/", 1001)
    val c = track(3, "Другой", "ИСКРА", "Лёд", 13L, "/Download/Test//")
    val d = track(4, null, "<unknown>", "<unknown>", 0L, "Recordings/", music = false)
    val e = track(5, "Glacé", "", null, 0L, "")
    val index = DeviceIndex(listOf(a, b, d, d, e, c))
    check(index.count == 5 && index.hasOther)
    check(d.track.title == "Файл-4" && d.track.artist.isEmpty() && d.track.album.isEmpty())
    check(d.track.name == "Файл-4.m4a" && c.track.folder == "Download/Test")
    val tab = DeviceTab.TRACKS
    val recent = DeviceSort.RECENT
    fun results(term: String, sort: DeviceSort = recent, all: Boolean = false) =
        index.view(tab, all, term, sort).tracks
    check(results("").map { it.uri } == listOf(e, c, b, a).map { it.track.uri })
    check(results("искрА темно") == listOf(a.track))
    check(results("тёмно 1") == listOf(a.track))
    check(results("GLACE") == listOf(e.track))
    check(results("recordings", all = true) == listOf(d.track))
    check(results("recordings").isEmpty())
    check(results("", DeviceSort.NAME).last() == a.track)
    check(results("", DeviceSort.ARTIST).last() == e.track)
    check(results("", DeviceSort.LENGTH, true).last() == a.track)
    val albums = index.view(DeviceTab.ALBUMS, false, "лед", recent)
    check(albums.groups.size == 2)
    val mixed = albums.groups.single { it.detail.startsWith("Разные") }
    val tracks = index.view(DeviceTab.ALBUMS, false, "", DeviceSort.NAME, mixed.id).tracks
    check(tracks == listOf(b.track, a.track))
    check(index.view(DeviceTab.ALBUMS, false, "Свет", recent).groups == listOf(mixed))
    val artists = index.view(DeviceTab.ARTISTS, true, "ИСКРА", recent)
    val artist = artists.groups.single()
    check(artist.detail == "2 трека")
    check(index.view(DeviceTab.ARTISTS, true, "", recent, artist.id).tracks == listOf(c.track, a.track))
    val folders = index.view(DeviceTab.FOLDERS, false, "test", recent)
    check(folders.groups.size == 2 && folders.groups.map { it.id }.distinct().size == 2)
    check(index.view(DeviceTab.FOLDERS, true, "", recent).groups.size == 4)
    check(index.view(DeviceTab.ALBUMS, false, "", recent, "removed").group == null)
    val large = DeviceIndex((1..12_000).map {
        track(it, "Сигнал $it", "Волна " + it % 87, "Серия " + it % 100, it % 100L + 1, "Music/T/" + it % 216)
    })
    for (mode in DeviceTab.entries) {
        val page = large.view(mode, false, "", recent)
        if (mode == DeviceTab.TRACKS) {
            check(page.tracks.size == 12000)
        } else {
            check(page.groups.sumOf { large.view(mode, false, "", recent, it.id).tracks.size } == 12000)
        }
    }
    check(large.view(tab, true, "Сигнал 12000", recent).tracks.size == 1)
    println("Device library OK: 12000 tracks, distinct IDs, music privacy, 4 tabs and sort orders, tags and folder collisions")
}
