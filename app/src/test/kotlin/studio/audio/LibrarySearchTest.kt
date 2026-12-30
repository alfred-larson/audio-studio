package studio.audio

import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

fun main() {
    fun song(name: String, artist: String = "", album: String = "", folder: String = "") =
        LibraryTrack("content://sample/$name", "$name.flac", folder, artist = artist, album = album)
    val wave = song("Зелёная Волна", "Лаванда")
    val gears = song("Night bus", "Machine Room", "Glacé")
    val concert = song("Tape 17", "c0ncert")
    val number = song("Track 17", "Voice")
    val turns = song("Контур", "pr1smfl0w", folder = "Записи")
    val signs = song("★★★")
    val songs = listOf(gears, turns, number, concert, wave, signs)
    fun first(term: String, expected: LibraryTrack) {
        val hits = songs.ranked(term)
        check(hits.items.firstOrNull() == expected && !hits.approximate) { "Search $term: " + hits.items.map { it.title } }
    }
    first("machineroom", gears)
    first("MACHINE Room", gears)
    first("ьфсрштукщщь", gears)
    first("Glace bus", gears)
    first("GlaCe\u0301", gears)
    first("лаванда", wave)
    first("kfdfylf", wave)
    first("Zelenaya volna", wave)
    first("ЛАВ зелен", wave)
    first("ЗаПи", turns)
    first("prismflow", turns)
    first("CONCERT", concert)
    first("★★★", signs)
    check(songs.matches("track 17").single() == number)
    check(songs.matches("Tape 18").isEmpty())
    check(songs.matches("!?!?!").isEmpty())
    check(songs.matches(" ") === songs)
    check(songs.matches("машина").isEmpty())
    val direct = song("Machnie")
    for (term in listOf("machnie", "macine", "machinee", "mashine", "night mashine")) {
        val result = songs.ranked(term)
        check(result.approximate && result.items == listOf(gears)) { "Typo $term" }
    }
    val exact = (songs + direct).ranked("machnie")
    check(!exact.approximate && exact.items == listOf(direct))
    check(songs.ranked("Mchine buus").items.isEmpty())
    val best = song("Machine")
    val titles = listOf(song("Dust", "Hey", "Machine"), gears, song("Big machine"), best)
    check(titles.matches("machine") == listOf(best, gears, titles[2], titles[0]))
    check(songs.matches("buz").isEmpty())
    check(songs.matches("T4p3").isEmpty())
    fun local(id: String, title: String, music: Boolean = true) = DeviceSong.read(
        id, "Flashlight $title.wav", title, "TAPE", "Tape 15", "Music/", 2000, 0, 1, 0, music)
    val recording = local("content://phone/14", "Cut", music = false)
    val file = local("content://phone/15", "Take")
    val device = DeviceIndex(listOf(file, recording, local(gears.uri, "Old spelling")))
    val project = LibraryTrack(PROJECT_REF + "12", "Take 2", folder = "Проекты")
    val remote = LibraryTrack(DAV_REF + "13", "Take 1", "Outside")
    val server = LibraryTrack(SERVER_REF + "16", "Cut 1")
    val opened = listOf(listOf(gears, remote), listOf(server, remote, file.track))
    fun combined(term: String) = searchSources(term, songs, listOf(project), device, opened)
    check(combined("Cut").items == listOf(server))
    check(combined("TAKE").items == listOf(file.track, project, remote))
    check(combined("проекты").items == listOf(project))
    check(combined("Flashlight").items == listOf(gears, file.track))
    check(combined("Old spelling").items.single() == gears)
    check(combined("machnie").run { approximate && items.single() == gears })
    check(combined("  ").items.isEmpty())
    check(project.searchDetail(true) == "Проект")
    check(remote.searchDetail(false) == "WebDAV" && server.searchDetail(false) == "Мой сервер")
    check(file.track.searchDetail(false) == "На устройстве · TAPE · 0:02")
    val match = searchSources("machnie", songs, listOf(direct), null, emptyList())
    check(!match.approximate && match.items == listOf(direct))
    val twin = file.track.copy(uri = DAV_REF + "26")
    check(searchSources("TAKE", listOf(twin), emptyList(), device, emptyList()).items == listOf(twin, file.track))
    val alphabet = "fktpqbxn"
    val rng = Random(23)
    repeat(2500) {
        val token = buildString { repeat(rng.nextInt(8, 24)) { append(alphabet.random(rng)) } }
        val index = rng.nextInt(0, token.lastIndex)
        val a = token.take(index)
        val b = token.substring(index + 1)
        val t = song(token)
        for (miss in listOf(a + b, a + "j" + b, a + "j" + token[index] + b, a + b[0] + token[index] + b.drop(1))) {
            check(LibraryQueryText(miss).score(t) >= 0) { "$miss for $token" }
        }
        check(LibraryQueryText(a + "jj" + token.substring(index + 2)).score(t) == -1)
    }
    val huge = List(12_000) { i -> song("Ночной тест $i", "Сигнал " + (i % 80), "Part " + (i % 100)) }
    check(huge.matches("Ночной тест 11999").single() == huge.last())
    check(huge.matches("signal").size == huge.size)
    check(huge.ranked("сигнла").items.size == huge.size)
    var checks = 0
    check(runCatching { huge.ranked("zzzzz") { if (++checks > 2) throw CancellationException() } }.exceptionOrNull()
        is CancellationException && checks == 3)
    val hits = searchSources("Ночной тест 11999", emptyList(), emptyList(), null, listOf(huge, huge))
    check(hits.items.single() == huge.last())
    checks = 0
    check(runCatching {
        searchSources("zzzzz", emptyList(), emptyList(), device, listOf(huge)) {
            if (++checks > 2) throw CancellationException()
        }
    }.exceptionOrNull() is CancellationException && checks == 3)
    println("Combined search: device files, renamed titles, projects, server and WebDAV, unsaved songs, URI deduplication OK")
    println("Local search: ranked hits, layout, Cyrillic transliteration, digits, 12,500 typo probes, symbols, cancellation and 12k library OK")
}
